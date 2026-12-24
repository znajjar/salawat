package com.salawat.app.auth

import android.content.Context
import com.salawat.app.data.ApiClient
import com.salawat.app.data.ApiException
import com.salawat.app.data.SessionStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

/**
 * Process-wide token lifecycle manager shared by [com.salawat.app.ui.SalawatViewModel]
 * and all background BroadcastReceivers / AppWidgetProviders.
 *
 * Guarantees single-flight token refresh via [Mutex], proactive refresh within 60 seconds
 * of JWT expiry, safe bypass for legacy non-JWT tokens without refresh tokens, and strict
 * preservation of [SessionStore] during transient network/5xx errors.
 */
class TokenManager(
    private val store: AuthTokenStore,
    private val registry: AuthProviderRegistry = AuthProviderRegistry(),
    private val configFetcher: suspend (String) -> AuthConfig? = { baseUrl ->
        ApiClient(tokenManager = null).getConfig(baseUrl).auth
    },
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val refreshLeewayMillis: Long = DEFAULT_REFRESH_LEEWAY_MILLIS,
    private val configFetcherWithClient: (suspend (String, OkHttpClient?) -> AuthConfig?)? = null
) {
    private val refreshMutex = Mutex()

    private val _sessionExpiredMessages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val sessionExpiredMessages: SharedFlow<String> = _sessionExpiredMessages.asSharedFlow()

    /**
     * Returns an up-to-date access token, proactively refreshing JWT tokens within 60s of expiry.
     * Legacy non-JWT tokens (without a refresh token) are returned untouched.
     *
     * Throws [ApiException] (401) ONLY if `refresh_url` explicitly invalidates the session (`400`/`401`/`403`).
     * On transient/network errors, preserves [store] and returns the current token so callers degrade gracefully.
     */
    suspend fun getValidAccessToken(
        baseUrl: String,
        fallbackToken: String? = null,
        httpClient: OkHttpClient? = null
    ): String? {
        val currentToken = store.authToken ?: fallbackToken
        if (currentToken.isNullOrBlank()) return null

        val storedRefresh = store.refreshToken
        if (!isJwtToken(currentToken) && storedRefresh.isNullOrBlank()) {
            // Legacy 64-char Salawat session token: never attempt OIDC refresh.
            return currentToken
        }

        val expiresAt = store.tokenExpiresAtMillis ?: parseJwtExpiryMillis(currentToken)
        if (!isTokenExpiringSoon(expiresAt, nowMillis = clockMillis(), leewayMillis = refreshLeewayMillis)) {
            return currentToken
        }
        if (storedRefresh.isNullOrBlank()) {
            return currentToken
        }

        return refreshMutex.withLock {
            val latestToken = store.authToken ?: fallbackToken
            if (latestToken.isNullOrBlank()) return@withLock null

            val latestExpiry = store.tokenExpiresAtMillis ?: parseJwtExpiryMillis(latestToken)
            if (
                latestToken != currentToken &&
                !isTokenExpiringSoon(latestExpiry, nowMillis = clockMillis(), leewayMillis = refreshLeewayMillis)
            ) {
                return@withLock latestToken
            }
            if (!isTokenExpiringSoon(latestExpiry, nowMillis = clockMillis(), leewayMillis = refreshLeewayMillis)) {
                return@withLock latestToken
            }

            when (val result = performRefreshLocked(baseUrl, httpClient)) {
                is AuthRefreshResult.Refreshed -> result.tokens.accessToken
                is AuthRefreshResult.SessionExpired -> {
                    markSessionExpiredLocked(result.message)
                    throw ApiException(401, result.message)
                }
                is AuthRefreshResult.TransientError,
                is AuthRefreshResult.NotRefreshable -> latestToken
            }
        }
    }

    /**
     * Single-flight reactive refresh invoked when an authenticated API call returns HTTP 401.
     *
     * - Re-checks if another concurrent caller already rotated the access token.
     * - Persists rotated tokens on success.
     * - NEVER clears [store] on network/5xx errors; only marks session expired on explicit
     *   `400`/`401`/`403` from `refresh_url`.
     */
    suspend fun refreshOnUnauthorized(
        baseUrl: String,
        failedAccessToken: String,
        httpClient: OkHttpClient? = null
    ): AuthRefreshResult = refreshMutex.withLock {
        val currentToken = store.authToken
        if (!currentToken.isNullOrBlank() && currentToken != failedAccessToken) {
            return@withLock AuthRefreshResult.Refreshed(
                AuthTokens(
                    accessToken = currentToken,
                    refreshToken = store.refreshToken,
                    expiresAtMillis = store.tokenExpiresAtMillis,
                    providerMode = store.authProviderMode ?: AUTH_MODE_OIDC
                )
            )
        }

        val currentRefresh = store.refreshToken
        if (currentRefresh.isNullOrBlank()) {
            return@withLock AuthRefreshResult.NotRefreshable
        }

        when (val result = performRefreshLocked(baseUrl, httpClient)) {
            is AuthRefreshResult.Refreshed -> result
            is AuthRefreshResult.SessionExpired -> {
                markSessionExpiredLocked(result.message)
                result
            }
            is AuthRefreshResult.TransientError -> result
            is AuthRefreshResult.NotRefreshable -> result
        }
    }

    private suspend fun performRefreshLocked(
        baseUrl: String,
        httpClient: OkHttpClient?
    ): AuthRefreshResult {
        val refreshToken = store.refreshToken ?: return AuthRefreshResult.NotRefreshable
        val authConfig = resolveAuthConfigLocked(baseUrl, httpClient)
            ?: return AuthRefreshResult.TransientError("Unable to load auth configuration for token refresh")

        if (!authConfig.isOidc && authConfig.effectiveRefreshUrl == null) {
            return AuthRefreshResult.NotRefreshable
        }

        val provider = registry.resolve(authConfig)
        val result = provider.refreshTokens(authConfig, refreshToken, httpClient)
        if (result is AuthRefreshResult.Refreshed) {
            store.saveTokens(result.tokens)
        }
        return result
    }

    private suspend fun resolveAuthConfigLocked(
        baseUrl: String,
        httpClient: OkHttpClient?
    ): AuthConfig? {
        val cached = store.getCachedAuthConfig(baseUrl)
        if (cached != null && (!cached.isOidc || cached.effectiveRefreshUrl != null)) {
            return cached
        }
        return try {
            val fetched = if (configFetcherWithClient != null) {
                configFetcherWithClient.invoke(baseUrl, httpClient)
            } else {
                configFetcher(baseUrl)
            }
            if (fetched != null) {
                store.setCachedAuthConfig(baseUrl, fetched)
            }
            fetched ?: cached
        } catch (_: Exception) {
            cached
        }
    }

    private fun markSessionExpiredLocked(reason: String) {
        store.clearAuth()
        val msg = reason.trim().takeIf { it.isNotEmpty() }
            ?: "Your session expired. Please sign in again."
        _sessionExpiredMessages.tryEmit(msg)
    }

    companion object {
        @Volatile
        private var instance: TokenManager? = null

        fun getInstance(context: Context): TokenManager {
            return instance ?: synchronized(this) {
                instance ?: TokenManager(
                    store = SessionStore(context.applicationContext),
                    configFetcherWithClient = { baseUrl, client ->
                        ApiClient(tokenManager = null, httpClient = client).getConfig(baseUrl).auth
                    }
                ).also { instance = it }
            }
        }
    }
}

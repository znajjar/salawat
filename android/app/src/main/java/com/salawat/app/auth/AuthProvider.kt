package com.salawat.app.auth

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AuthException(
    message: String,
    val statusCode: Int? = null,
    cause: Throwable? = null
) : Exception(message, cause)

/**
 * Modular authentication provider contract for Salawat Android.
 *
 * Developers integrating a custom authentication service can implement [AuthProvider]
 * and register it with [AuthProviderRegistry] without modifying UI or API plumbing.
 */
interface AuthProvider {
    val mode: String

    fun supports(config: AuthConfig): Boolean =
        config.mode.equals(mode, ignoreCase = true)

    suspend fun signInWithGoogleIdToken(
        serverUrl: String,
        config: AuthConfig,
        idToken: String
    ): AuthSignInResult {
        throw AuthException("Google ID token sign-in is not supported by auth mode '$mode'.")
    }

    suspend fun signInWithPassword(
        serverUrl: String,
        config: AuthConfig,
        email: String,
        password: String
    ): AuthSignInResult {
        throw AuthException("Email and password sign-in is not supported by auth mode '$mode'.")
    }

    suspend fun registerWithPassword(
        serverUrl: String,
        config: AuthConfig,
        email: String,
        password: String,
        displayName: String
    ): AuthSignInResult {
        throw AuthException("Account registration is not supported by auth mode '$mode'.")
    }

    fun buildBrowserAuthIntent(
        config: AuthConfig,
        redirectUri: String = DEFAULT_ANDROID_REDIRECT_URI,
        nowMillis: Long = System.currentTimeMillis()
    ): BrowserAuthRequest {
        throw AuthException("Browser PKCE sign-in is not supported by auth mode '$mode'.")
    }

    suspend fun exchangeAuthorizationCode(
        config: AuthConfig,
        code: String,
        pendingPkce: PendingPkceAuth
    ): AuthSignInResult {
        throw AuthException("Authorization code exchange is not supported by auth mode '$mode'.")
    }

    suspend fun refreshTokens(
        config: AuthConfig,
        refreshToken: String
    ): AuthRefreshResult = AuthRefreshResult.NotRefreshable

    suspend fun refreshTokens(
        config: AuthConfig,
        refreshToken: String,
        httpClient: OkHttpClient?
    ): AuthRefreshResult = refreshTokens(config, refreshToken)

    suspend fun logout(
        serverUrl: String,
        config: AuthConfig,
        accessToken: String?,
        refreshToken: String?
    ) {
        // Default no-op
    }
}

/**
 * Registry mapping server-advertised auth modes (e.g. "builtin", "oidc", or custom modes)
 * to concrete [AuthProvider] implementations.
 */
class AuthProviderRegistry(
    initialProviders: List<AuthProvider> = defaultProviders()
) {
    private val providers = LinkedHashMap<String, AuthProvider>()

    init {
        initialProviders.forEach { register(it) }
    }

    fun register(provider: AuthProvider) {
        providers[provider.mode.lowercase()] = provider
    }

    fun unregister(mode: String) {
        providers.remove(mode.lowercase())
    }

    fun get(mode: String): AuthProvider? = providers[mode.lowercase()]

    fun resolve(config: AuthConfig?): AuthProvider {
        if (config != null) {
            providers[config.mode.lowercase()]?.let { return it }
            providers.values.firstOrNull { it.supports(config) }?.let { return it }
        }
        return providers[AUTH_MODE_BUILTIN]
            ?: providers.values.firstOrNull()
            ?: throw IllegalStateException("No AuthProvider registered in AuthProviderRegistry")
    }

    fun registeredModes(): Set<String> = providers.keys.toSet()

    companion object {
        fun defaultAuthHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        fun defaultProviders(
            httpClient: OkHttpClient = defaultAuthHttpClient()
        ): List<AuthProvider> = listOf(
            BuiltinGoogleAuthProvider(),
            ExternalOidcAuthProvider(client = httpClient)
        )
    }
}

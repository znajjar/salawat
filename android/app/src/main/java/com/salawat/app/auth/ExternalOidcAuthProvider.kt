package com.salawat.app.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/**
 * External OAuth2/OIDC authentication provider (`mode == "oidc"`).
 *
 * Driven entirely by server-advertised [AuthConfig] endpoints and protocol settings from
 * `GET /api/config`, supporting:
 * - Native Google ID token exchange (`POST {native_google_url}`)
 * - Native email & password login and registration (`POST {native_login_url}`, `{native_register_url}`)
 * - Browser / Custom Tab Authorization Code + PKCE S256 (`{authorize_url}` + `POST {token_url}`)
 * - Refresh token rotation (`POST {refresh_url}` in JSON or form-encoded format)
 * - Best-effort remote logout (`POST {logout_url}`)
 */
class ExternalOidcAuthProvider(
    private val client: OkHttpClient = AuthProviderRegistry.defaultAuthHttpClient(),
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) : AuthProvider {
    override val mode: String = AUTH_MODE_OIDC

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    override suspend fun signInWithGoogleIdToken(
        serverUrl: String,
        config: AuthConfig,
        idToken: String
    ): AuthSignInResult {
        val url = config.endpoints.nativeGoogleUrl
            ?: throw AuthException("Native Google sign-in is not configured on this server.")
        val clientId = requireAndroidClientId(config)
        val payload = JSONObject()
            .put("id_token", idToken)
            .put("client_id", clientId)
        val responseJson = executeJsonPost(url, payload)
        val tokens = parseTokenResponse(responseJson)
        return AuthSignInResult(tokens = tokens, user = null)
    }

    override suspend fun signInWithPassword(
        serverUrl: String,
        config: AuthConfig,
        email: String,
        password: String
    ): AuthSignInResult {
        val url = config.endpoints.nativeLoginUrl
            ?: throw AuthException("Email and password sign-in is not configured on this server.")
        val clientId = requireAndroidClientId(config)
        val payload = JSONObject()
            .put("email", email.trim())
            .put("password", password)
            .put("client_id", clientId)
        val responseJson = executeJsonPost(url, payload)
        val tokens = parseTokenResponse(responseJson)
        return AuthSignInResult(tokens = tokens, user = null)
    }

    override suspend fun registerWithPassword(
        serverUrl: String,
        config: AuthConfig,
        email: String,
        password: String,
        displayName: String
    ): AuthSignInResult {
        val url = config.endpoints.nativeRegisterUrl
            ?: throw AuthException("Account registration is not configured on this server.")
        val clientId = requireAndroidClientId(config)
        val payload = JSONObject()
            .put("email", email.trim())
            .put("password", password)
            .put("display_name", displayName.trim())
            .put("client_id", clientId)
        val responseJson = executeJsonPost(url, payload)
        val tokens = parseTokenResponse(responseJson)
        return AuthSignInResult(tokens = tokens, user = null)
    }

    override fun buildBrowserAuthIntent(
        config: AuthConfig,
        redirectUri: String,
        nowMillis: Long
    ): BrowserAuthRequest {
        val authorizeEndpoint = config.endpoints.authorizeUrl
            ?: throw AuthException("Browser sign-in authorize URL is not configured on this server.")
        if (config.endpoints.tokenUrl.isNullOrBlank()) {
            throw AuthException("Browser sign-in token URL is not configured on this server.")
        }
        val clientId = requireAndroidClientId(config)
        val pending = PkceHelper.createPendingAuth(
            redirectUri = redirectUri,
            nowMillis = nowMillis
        )
        val codeChallenge = PkceHelper.computeCodeChallenge(pending.codeVerifier)
        val authorizeUrl = PkceHelper.buildAuthorizeUrl(
            authorizeEndpoint = authorizeEndpoint,
            clientId = clientId,
            redirectUri = pending.redirectUri,
            scopes = config.scopes,
            state = pending.state,
            codeChallenge = codeChallenge
        )
        return BrowserAuthRequest(
            authorizeUrl = authorizeUrl,
            pendingPkce = pending
        )
    }

    override suspend fun exchangeAuthorizationCode(
        config: AuthConfig,
        code: String,
        pendingPkce: PendingPkceAuth
    ): AuthSignInResult {
        val tokenUrl = config.endpoints.tokenUrl
            ?: throw AuthException("OAuth token endpoint is not configured on this server.")
        val clientId = requireAndroidClientId(config)

        val requestBody: RequestBody = if (config.protocol.isTokenRequestJson) {
            JSONObject()
                .put("grant_type", "authorization_code")
                .put("code", code)
                .put("redirect_uri", pendingPkce.redirectUri)
                .put("client_id", clientId)
                .put("code_verifier", pendingPkce.codeVerifier)
                .toString()
                .toRequestBody(jsonMedia)
        } else {
            FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", pendingPkce.redirectUri)
                .add("client_id", clientId)
                .add("code_verifier", pendingPkce.codeVerifier)
                .build()
        }

        val responseJson = executePost(tokenUrl, requestBody)
        val tokens = parseTokenResponse(responseJson)
        return AuthSignInResult(tokens = tokens, user = null)
    }

    override suspend fun refreshTokens(
        config: AuthConfig,
        refreshToken: String
    ): AuthRefreshResult = refreshTokens(config, refreshToken, httpClient = null)

    override suspend fun refreshTokens(
        config: AuthConfig,
        refreshToken: String,
        httpClient: OkHttpClient?
    ): AuthRefreshResult = withContext(Dispatchers.IO) {
        val effectiveClient = httpClient ?: client
        val refreshUrl = config.effectiveRefreshUrl ?: return@withContext AuthRefreshResult.NotRefreshable
        val clientId = config.clients.android

        val requestBody: RequestBody = if (config.protocol.isRefreshRequestJson) {
            val payload = JSONObject().put("refresh_token", refreshToken)
            if (!clientId.isNullOrBlank()) {
                payload.put("client_id", clientId)
            }
            payload.toString().toRequestBody(jsonMedia)
        } else {
            FormBody.Builder().apply {
                add("grant_type", "refresh_token")
                add("refresh_token", refreshToken)
                if (!clientId.isNullOrBlank()) {
                    add("client_id", clientId)
                }
            }.build()
        }

        val request = Request.Builder()
            .url(refreshUrl)
            .header("Accept", "application/json")
            .post(requestBody)
            .build()

        try {
            effectiveClient.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    return@withContext try {
                        val json = JSONObject(raw)
                        val tokens = parseTokenResponse(json, previousRefreshToken = refreshToken)
                        AuthRefreshResult.Refreshed(tokens)
                    } catch (e: Exception) {
                        AuthRefreshResult.TransientError(
                            message = e.message ?: "Invalid refresh response payload",
                            statusCode = response.code
                        )
                    }
                }

                val errMsg = extractErrorMessage(raw, response.code)
                if (response.code == 400 || response.code == 401 || response.code == 403) {
                    AuthRefreshResult.SessionExpired(
                        statusCode = response.code,
                        message = errMsg
                    )
                } else {
                    AuthRefreshResult.TransientError(
                        message = errMsg,
                        statusCode = response.code
                    )
                }
            }
        } catch (e: IOException) {
            AuthRefreshResult.TransientError(
                message = e.message ?: "Network error while refreshing session"
            )
        } catch (e: Exception) {
            AuthRefreshResult.TransientError(
                message = e.message ?: "Unexpected error while refreshing session"
            )
        }
    }

    override suspend fun logout(
        serverUrl: String,
        config: AuthConfig,
        accessToken: String?,
        refreshToken: String?
    ) {
        val logoutUrl = config.endpoints.logoutUrl ?: return
        withContext(Dispatchers.IO) {
            try {
                val payload = JSONObject()
                if (!refreshToken.isNullOrBlank()) {
                    payload.put("refresh_token", refreshToken)
                }
                val reqBuilder = Request.Builder()
                    .url(logoutUrl)
                    .header("Accept", "application/json")
                    .post(payload.toString().toRequestBody(jsonMedia))
                if (!accessToken.isNullOrBlank()) {
                    reqBuilder.header("Authorization", "Bearer $accessToken")
                }
                client.newCall(reqBuilder.build()).execute().close()
            } catch (_: Exception) {
                // Best-effort remote logout; local sign-out always succeeds
            }
        }
    }

    private fun requireAndroidClientId(config: AuthConfig): String =
        config.clients.android?.takeIf { it.isNotBlank() }
            ?: throw AuthException("Android OAuth client ID is not configured on this server.")

    private suspend fun executeJsonPost(url: String, payload: JSONObject): JSONObject =
        executePost(url, payload.toString().toRequestBody(jsonMedia))

    private suspend fun executePost(url: String, body: RequestBody): JSONObject =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .post(body)
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw AuthException(
                        message = extractErrorMessage(raw, response.code),
                        statusCode = response.code
                    )
                }
                if (raw.isBlank()) {
                    throw AuthException("Empty response from authentication server.", response.code)
                }
                try {
                    JSONObject(raw)
                } catch (e: Exception) {
                    throw AuthException(
                        message = "Invalid JSON response from authentication server.",
                        statusCode = response.code,
                        cause = e
                    )
                }
            }
        }

    internal fun parseTokenResponse(
        json: JSONObject,
        previousRefreshToken: String? = null
    ): AuthTokens {
        val accessToken = json.optNullableString("access_token")
            ?: json.optNullableString("token")
            ?: throw AuthException("Authentication response did not include an access_token.")

        // Preserve refresh token rotation: prefer new refresh_token if issued, else retain previous.
        val refreshToken = json.optNullableString("refresh_token") ?: previousRefreshToken

        val expiresInSeconds = parseOptionalPositiveLong(json, "expires_in")
            ?: parseOptionalPositiveLong(json, "expires_in_seconds")

        val expiresAtMillis = computeTokenExpiryMillis(
            accessToken = accessToken,
            expiresInSeconds = expiresInSeconds,
            nowMillis = clockMillis()
        )

        return AuthTokens(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtMillis = expiresAtMillis,
            providerMode = AUTH_MODE_OIDC,
            tokenType = json.optNullableString("token_type")
        )
    }

    private fun parseOptionalPositiveLong(json: JSONObject, key: String): Long? {
        if (!json.has(key) || json.isNull(key)) return null
        return try {
            val value = json.getDouble(key).toLong()
            if (value > 0L) value else null
        } catch (_: Exception) {
            null
        }
    }

    private fun extractErrorMessage(raw: String, statusCode: Int): String {
        val parsed = try {
            val json = JSONObject(raw)
            json.optNullableString("error_description")
                ?: json.optNullableString("message")
                ?: json.optNullableString("error")
        } catch (_: Exception) {
            null
        }
        return parsed ?: "Authentication failed ($statusCode)"
    }
}

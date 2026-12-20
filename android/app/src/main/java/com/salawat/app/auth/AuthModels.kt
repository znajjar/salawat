package com.salawat.app.auth

import com.salawat.app.data.ApiException
import com.salawat.app.data.User
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

const val AUTH_MODE_BUILTIN = "builtin"
const val AUTH_MODE_OIDC = "oidc"

const val DEFAULT_ANDROID_REDIRECT_URI = "salawat://auth/callback"
const val ALT_ANDROID_REDIRECT_URI = "com.salawat.app://auth/callback"

const val TOKEN_FORMAT_FORM = "form"
const val TOKEN_FORMAT_JSON = "json"

const val DEFAULT_REFRESH_LEEWAY_MILLIS = 60_000L

data class AuthClientsConfig(
    val web: String? = null,
    val android: String? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("web", web ?: JSONObject.NULL)
        .put("android", android ?: JSONObject.NULL)

    companion object {
        fun fromJson(obj: JSONObject?): AuthClientsConfig {
            if (obj == null) return AuthClientsConfig()
            return AuthClientsConfig(
                web = obj.optNullableString("web"),
                android = obj.optNullableString("android")
            )
        }
    }
}

data class AuthEndpointsConfig(
    val authorizeUrl: String? = null,
    val tokenUrl: String? = null,
    val refreshUrl: String? = null,
    val logoutUrl: String? = null,
    val handoffUrl: String? = null,
    val sessionCheckUrl: String? = null,
    val sessionTokenUrl: String? = null,
    val nativeGoogleUrl: String? = null,
    val nativeLoginUrl: String? = null,
    val nativeRegisterUrl: String? = null,
    val accountUrl: String? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("authorize_url", authorizeUrl ?: JSONObject.NULL)
        .put("token_url", tokenUrl ?: JSONObject.NULL)
        .put("refresh_url", refreshUrl ?: JSONObject.NULL)
        .put("logout_url", logoutUrl ?: JSONObject.NULL)
        .put("handoff_url", handoffUrl ?: JSONObject.NULL)
        .put("session_check_url", sessionCheckUrl ?: JSONObject.NULL)
        .put("session_token_url", sessionTokenUrl ?: JSONObject.NULL)
        .put("native_google_url", nativeGoogleUrl ?: JSONObject.NULL)
        .put("native_login_url", nativeLoginUrl ?: JSONObject.NULL)
        .put("native_register_url", nativeRegisterUrl ?: JSONObject.NULL)
        .put("account_url", accountUrl ?: JSONObject.NULL)

    companion object {
        fun fromJson(obj: JSONObject?): AuthEndpointsConfig {
            if (obj == null) return AuthEndpointsConfig()
            return AuthEndpointsConfig(
                authorizeUrl = obj.optNullableString("authorize_url"),
                tokenUrl = obj.optNullableString("token_url"),
                refreshUrl = obj.optNullableString("refresh_url"),
                logoutUrl = obj.optNullableString("logout_url"),
                handoffUrl = obj.optNullableString("handoff_url"),
                sessionCheckUrl = obj.optNullableString("session_check_url"),
                sessionTokenUrl = obj.optNullableString("session_token_url"),
                nativeGoogleUrl = obj.optNullableString("native_google_url"),
                nativeLoginUrl = obj.optNullableString("native_login_url"),
                nativeRegisterUrl = obj.optNullableString("native_register_url"),
                accountUrl = obj.optNullableString("account_url")
            )
        }
    }
}

data class AuthProtocolConfig(
    val tokenRequestFormat: String = TOKEN_FORMAT_FORM,
    val refreshRequestFormat: String = TOKEN_FORMAT_FORM
) {
    val isTokenRequestJson: Boolean
        get() = tokenRequestFormat.equals(TOKEN_FORMAT_JSON, ignoreCase = true)

    val isRefreshRequestJson: Boolean
        get() = refreshRequestFormat.equals(TOKEN_FORMAT_JSON, ignoreCase = true)

    fun toJson(): JSONObject = JSONObject()
        .put("token_request_format", tokenRequestFormat)
        .put("refresh_request_format", refreshRequestFormat)

    companion object {
        fun fromJson(obj: JSONObject?, endpoints: AuthEndpointsConfig = AuthEndpointsConfig()): AuthProtocolConfig {
            val defaultRefreshFormat = if (
                endpoints.refreshUrl != null && endpoints.refreshUrl != endpoints.tokenUrl
            ) {
                TOKEN_FORMAT_JSON
            } else {
                TOKEN_FORMAT_FORM
            }
            if (obj == null) {
                return AuthProtocolConfig(
                    tokenRequestFormat = TOKEN_FORMAT_FORM,
                    refreshRequestFormat = defaultRefreshFormat
                )
            }
            val tokenFormat = obj.optNullableString("token_request_format")
                ?.lowercase()
                ?.takeIf { it == TOKEN_FORMAT_FORM || it == TOKEN_FORMAT_JSON }
                ?: TOKEN_FORMAT_FORM
            val refreshFormat = obj.optNullableString("refresh_request_format")
                ?.lowercase()
                ?.takeIf { it == TOKEN_FORMAT_FORM || it == TOKEN_FORMAT_JSON }
                ?: defaultRefreshFormat
            return AuthProtocolConfig(
                tokenRequestFormat = tokenFormat,
                refreshRequestFormat = refreshFormat
            )
        }
    }
}

data class AuthFeaturesConfig(
    val pkceWeb: Boolean = false,
    val pkceAndroid: Boolean = false,
    val pwaHandoff: Boolean = false,
    val cookieSso: Boolean = false,
    val nativeGoogle: Boolean = false,
    val nativePassword: Boolean = false,
    val nativeRegister: Boolean = false,
    val builtinGoogle: Boolean = false,
    val devAuth: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("pkce_web", pkceWeb)
        .put("pkce_android", pkceAndroid)
        .put("pwa_handoff", pwaHandoff)
        .put("cookie_sso", cookieSso)
        .put("native_google", nativeGoogle)
        .put("native_password", nativePassword)
        .put("native_register", nativeRegister)
        .put("builtin_google", builtinGoogle)
        .put("dev_auth", devAuth)

    companion object {
        fun fromJson(
            obj: JSONObject?,
            mode: String,
            clients: AuthClientsConfig,
            endpoints: AuthEndpointsConfig,
            fallbackBuiltinGoogle: Boolean = false,
            fallbackDevAuth: Boolean = false
        ): AuthFeaturesConfig {
            val isOidc = mode.equals(AUTH_MODE_OIDC, ignoreCase = true)
            val computedPkceWeb = isOidc && clients.web != null && endpoints.authorizeUrl != null && endpoints.tokenUrl != null
            val computedPkceAndroid = isOidc && clients.android != null && endpoints.authorizeUrl != null && endpoints.tokenUrl != null
            val computedPwaHandoff = isOidc && clients.web != null && endpoints.handoffUrl != null
            val computedCookieSso = isOidc && clients.web != null && endpoints.sessionCheckUrl != null && endpoints.sessionTokenUrl != null
            val computedNativeGoogle = isOidc && clients.android != null && endpoints.nativeGoogleUrl != null
            val computedNativePassword = isOidc && clients.android != null && endpoints.nativeLoginUrl != null
            val computedNativeRegister = isOidc && clients.android != null && endpoints.nativeRegisterUrl != null

            if (obj == null) {
                return AuthFeaturesConfig(
                    pkceWeb = computedPkceWeb,
                    pkceAndroid = computedPkceAndroid,
                    pwaHandoff = computedPwaHandoff,
                    cookieSso = computedCookieSso,
                    nativeGoogle = computedNativeGoogle,
                    nativePassword = computedNativePassword,
                    nativeRegister = computedNativeRegister,
                    builtinGoogle = fallbackBuiltinGoogle,
                    devAuth = fallbackDevAuth
                )
            }
            return AuthFeaturesConfig(
                pkceWeb = obj.optBoolean("pkce_web", computedPkceWeb),
                pkceAndroid = obj.optBoolean("pkce_android", computedPkceAndroid),
                pwaHandoff = obj.optBoolean("pwa_handoff", computedPwaHandoff),
                cookieSso = obj.optBoolean("cookie_sso", computedCookieSso),
                nativeGoogle = obj.optBoolean("native_google", computedNativeGoogle),
                nativePassword = obj.optBoolean("native_password", computedNativePassword),
                nativeRegister = obj.optBoolean("native_register", computedNativeRegister),
                builtinGoogle = obj.optBoolean("builtin_google", fallbackBuiltinGoogle),
                devAuth = obj.optBoolean("dev_auth", fallbackDevAuth)
            )
        }
    }
}

data class AuthConfig(
    val mode: String = AUTH_MODE_BUILTIN,
    val providerName: String = "Account",
    val issuer: String? = null,
    val scopes: String = "openid profile email",
    val googleClientId: String? = null,
    val clients: AuthClientsConfig = AuthClientsConfig(),
    val endpoints: AuthEndpointsConfig = AuthEndpointsConfig(),
    val protocol: AuthProtocolConfig = AuthProtocolConfig(),
    val features: AuthFeaturesConfig = AuthFeaturesConfig()
) {
    val isOidc: Boolean
        get() = mode.equals(AUTH_MODE_OIDC, ignoreCase = true)

    val isBuiltin: Boolean
        get() = !isOidc

    val effectiveRefreshUrl: String?
        get() = endpoints.refreshUrl ?: endpoints.tokenUrl

    fun toJson(): JSONObject = JSONObject()
        .put("mode", mode)
        .put("provider_name", providerName)
        .put("issuer", issuer ?: JSONObject.NULL)
        .put("scopes", scopes)
        .put("google_client_id", googleClientId ?: JSONObject.NULL)
        .put("clients", clients.toJson())
        .put("endpoints", endpoints.toJson())
        .put("protocol", protocol.toJson())
        .put("features", features.toJson())

    companion object {
        fun builtinFallback(
            googleAuthEnabled: Boolean = false,
            googleClientId: String? = null,
            devAuthEnabled: Boolean = false
        ): AuthConfig = AuthConfig(
            mode = AUTH_MODE_BUILTIN,
            providerName = "Account",
            issuer = null,
            scopes = "openid profile email",
            googleClientId = googleClientId,
            clients = AuthClientsConfig(),
            endpoints = AuthEndpointsConfig(),
            protocol = AuthProtocolConfig(),
            features = AuthFeaturesConfig(
                builtinGoogle = googleAuthEnabled,
                devAuth = devAuthEnabled
            )
        )

        fun fromJson(
            obj: JSONObject,
            fallbackGoogleAuthEnabled: Boolean = false,
            fallbackGoogleClientId: String? = null,
            fallbackDevAuthEnabled: Boolean = false
        ): AuthConfig {
            val mode = obj.optNullableString("mode")?.lowercase() ?: AUTH_MODE_BUILTIN
            val providerName = obj.optNullableString("provider_name") ?: "Account"
            val issuer = obj.optNullableString("issuer")
            val scopes = obj.optNullableString("scopes") ?: "openid profile email"
            val googleClientId = obj.optNullableString("google_client_id") ?: fallbackGoogleClientId
            val clients = AuthClientsConfig.fromJson(
                if (!obj.isNull("clients")) obj.optJSONObject("clients") else null
            )
            val endpoints = AuthEndpointsConfig.fromJson(
                if (!obj.isNull("endpoints")) obj.optJSONObject("endpoints") else null
            )
            val protocol = AuthProtocolConfig.fromJson(
                obj = if (!obj.isNull("protocol")) obj.optJSONObject("protocol") else null,
                endpoints = endpoints
            )
            val features = AuthFeaturesConfig.fromJson(
                obj = if (!obj.isNull("features")) obj.optJSONObject("features") else null,
                mode = mode,
                clients = clients,
                endpoints = endpoints,
                fallbackBuiltinGoogle = fallbackGoogleAuthEnabled,
                fallbackDevAuth = fallbackDevAuthEnabled
            )
            return AuthConfig(
                mode = mode,
                providerName = providerName,
                issuer = issuer,
                scopes = scopes,
                googleClientId = googleClientId,
                clients = clients,
                endpoints = endpoints,
                protocol = protocol,
                features = features
            )
        }
    }
}

data class AuthTokens(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAtMillis: Long? = null,
    val providerMode: String = AUTH_MODE_OIDC,
    val tokenType: String? = null
)

data class AuthSignInResult(
    val tokens: AuthTokens,
    val user: User? = null
)

data class PendingPkceAuth(
    val state: String,
    val codeVerifier: String,
    val redirectUri: String,
    val createdAtMillis: Long
) {
    fun isExpired(
        nowMillis: Long = System.currentTimeMillis(),
        maxAgeMillis: Long = MAX_AGE_MILLIS
    ): Boolean = nowMillis - createdAtMillis > maxAgeMillis

    companion object {
        const val MAX_AGE_MILLIS: Long = 15 * 60 * 1000L
    }
}

data class BrowserAuthRequest(
    val authorizeUrl: String,
    val pendingPkce: PendingPkceAuth
)

data class AuthCallbackParams(
    val code: String?,
    val state: String?,
    val error: String?,
    val errorDescription: String?,
    val redirectUri: String
)

sealed class AuthRefreshResult {
    data class Refreshed(val tokens: AuthTokens) : AuthRefreshResult()
    data class SessionExpired(val statusCode: Int, val message: String) : AuthRefreshResult()
    data class TransientError(val message: String, val statusCode: Int? = null) : AuthRefreshResult()
    data object NotRefreshable : AuthRefreshResult()
}

interface AuthTokenStore {
    var authToken: String?
    var refreshToken: String?
    var tokenExpiresAtMillis: Long?
    var authProviderMode: String?
    var cachedAuthConfig: AuthConfig?
    fun getCachedAuthConfig(serverUrl: String): AuthConfig? = cachedAuthConfig
    fun setCachedAuthConfig(serverUrl: String, config: AuthConfig?) {
        cachedAuthConfig = config
    }
    fun saveTokens(tokens: AuthTokens)
    fun clearAuth()
}

/**
 * Returns true if [token] is a 3-segment dot-separated JWT (matching backend token routing).
 * Legacy 64-char hex Salawat session tokens contain no dots and return false.
 */
fun isJwtToken(token: String?): Boolean {
    val trimmed = token?.trim() ?: return false
    if (trimmed.isEmpty()) return false
    val parts = trimmed.split('.')
    if (parts.size != 3) return false
    return parts.all { segment ->
        segment.isNotEmpty() && segment.all { ch ->
            ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '='
        }
    }
}

/**
 * Decodes the JSON payload of a JWT using java.util.Base64 (available on JVM and Android API 26+).
 */
fun parseJwtPayload(token: String?): JSONObject? {
    if (!isJwtToken(token)) return null
    return try {
        val payloadSegment = token!!.trim().split('.')[1]
        val decoded = Base64.getUrlDecoder().decode(payloadSegment)
        JSONObject(String(decoded, StandardCharsets.UTF_8))
    } catch (_: Exception) {
        null
    }
}

/**
 * Extracts the JWT `exp` claim in epoch milliseconds, or null if unavailable/non-JWT.
 */
fun parseJwtExpiryMillis(token: String?): Long? {
    val payload = parseJwtPayload(token) ?: return null
    if (!payload.has("exp") || payload.isNull("exp")) return null
    val expSeconds = try {
        payload.getDouble("exp").toLong()
    } catch (_: Exception) {
        -1L
    }
    return if (expSeconds > 0L) expSeconds * 1000L else null
}

/**
 * Computes access-token expiry timestamp in epoch milliseconds from `expires_in` or JWT `exp`.
 */
fun computeTokenExpiryMillis(
    accessToken: String,
    expiresInSeconds: Long?,
    nowMillis: Long = System.currentTimeMillis()
): Long? {
    if (expiresInSeconds != null && expiresInSeconds > 0L) {
        return nowMillis + expiresInSeconds * 1000L
    }
    return parseJwtExpiryMillis(accessToken)
}

/**
 * Returns true if [expiresAtMillis] is known and within [leewayMillis] (default 60s) of expiring.
 */
fun isTokenExpiringSoon(
    expiresAtMillis: Long?,
    nowMillis: Long = System.currentTimeMillis(),
    leewayMillis: Long = DEFAULT_REFRESH_LEEWAY_MILLIS
): Boolean {
    if (expiresAtMillis == null || expiresAtMillis <= 0L) return false
    return nowMillis + leewayMillis >= expiresAtMillis
}

/**
 * Returns true when [rawUrl] matches either supported Android OAuth callback URI:
 * `salawat://auth/callback` or `com.salawat.app://auth/callback`.
 */
fun isAuthCallbackUrl(rawUrl: String?): Boolean = parseAuthCallbackUrl(rawUrl) != null

/**
 * Pure-JVM parser for Android OAuth2/OIDC callback deep links.
 * Supports `salawat://auth/callback` and `com.salawat.app://auth/callback`.
 */
fun parseAuthCallbackUrl(rawUrl: String?): AuthCallbackParams? {
    val trimmed = rawUrl?.trim() ?: return null
    if (trimmed.isEmpty()) return null
    val uri = try {
        URI(trimmed)
    } catch (_: Exception) {
        return null
    }
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "salawat" && scheme != "com.salawat.app") return null
    val host = uri.host?.lowercase() ?: return null
    if (host != "auth") return null
    val path = uri.path?.trimEnd('/') ?: ""
    if (path != "/callback") return null

    val params = mutableMapOf<String, String>()
    val rawQuery = uri.rawQuery
    if (!rawQuery.isNullOrEmpty()) {
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val value = if (idx >= 0) pair.substring(idx + 1) else ""
            val decodedKey = URLDecoder.decode(key, StandardCharsets.UTF_8.name())
            val decodedValue = URLDecoder.decode(value, StandardCharsets.UTF_8.name())
            if (decodedKey.isNotEmpty() && !params.containsKey(decodedKey)) {
                params[decodedKey] = decodedValue
            }
        }
    }

    return AuthCallbackParams(
        code = params["code"]?.takeIf { it.isNotBlank() },
        state = params["state"]?.takeIf { it.isNotBlank() },
        error = params["error"]?.takeIf { it.isNotBlank() },
        errorDescription = params["error_description"]?.takeIf { it.isNotBlank() },
        redirectUri = "$scheme://$host/callback"
    )
}

/**
 * Normalizes a server base URL for stable cache-key comparison (lowercasing scheme and host
 * and trimming trailing slashes while preserving any case-sensitive path prefix).
 */
fun normalizeServerUrl(url: String?): String? {
    val trimmed = url?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return null
    return try {
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        if (scheme == null || host == null) {
            trimmed
        } else {
            val port = if (uri.port != -1) ":${uri.port}" else ""
            val path = uri.rawPath?.trimEnd('/') ?: ""
            "$scheme://$host$port$path"
        }
    } catch (_: Exception) {
        trimmed
    }
}

/**
 * Decodes [cachedJson] only when [cachedServerUrl] matches [expectedServerUrl]
 * after URL normalization. Returns null for legacy unscoped caches (null/blank stored URL),
 * server URL mismatches, or malformed JSON.
 */
fun decodeScopedCachedAuthConfig(
    cachedJson: String?,
    cachedServerUrl: String?,
    expectedServerUrl: String
): AuthConfig? {
    val raw = cachedJson?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val storedUrl = normalizeServerUrl(cachedServerUrl) ?: return null
    val targetUrl = normalizeServerUrl(expectedServerUrl) ?: return null
    if (storedUrl != targetUrl) return null
    return try {
        AuthConfig.fromJson(JSONObject(raw))
    } catch (_: Exception) {
        null
    }
}

/**
 * Formats a clear, diagnostic user-facing error message when `GET {serverUrl}/api/config` fails.
 */
fun formatConfigLoadError(serverUrl: String, error: Throwable): String {
    val cleanUrl = normalizeServerUrl(serverUrl) ?: serverUrl.trim().ifEmpty { "the server" }
    val detail = error.message?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        error is ApiException -> {
            val msg = detail ?: "HTTP ${error.statusCode}"
            "Could not load sign-in configuration from $cleanUrl ($msg). Check the server and try again."
        }
        detail != null -> {
            "Could not connect to $cleanUrl ($detail). Check your internet connection and try again."
        }
        else -> {
            "Could not connect to $cleanUrl. Check your internet connection and try again."
        }
    }
}

internal fun JSONObject.optNullableString(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key, "").trim().takeIf { it.isNotEmpty() }
}

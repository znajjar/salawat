package com.salawat.app.auth

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Pure-JVM RFC 7636 PKCE (S256) generator and OAuth2 authorize URI builder.
 * Uses only standard Java APIs (available on JVM and Android minSdk >= 26)
 * so unit tests run with zero Android framework mocks.
 */
object PkceHelper {
    private val secureRandom = SecureRandom()
    private val urlEncoder = Base64.getUrlEncoder().withoutPadding()

    /**
     * Generates a cryptographically random URL-safe PKCE code verifier.
     * Default 48 random bytes encodes to 64 URL-safe characters (within RFC 7636's 43..128 range).
     */
    fun generateCodeVerifier(byteLength: Int = 48): String {
        val clampedBytes = byteLength.coerceIn(32, 48)
        val bytes = ByteArray(clampedBytes)
        secureRandom.nextBytes(bytes)
        return urlEncoder.encodeToString(bytes)
    }

    /**
     * Computes `BASE64URL-ENCODE(SHA256(ASCII(codeVerifier)))` without padding per RFC 7636 S256.
     */
    fun computeCodeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
        return urlEncoder.encodeToString(digest)
    }

    /**
     * Generates a cryptographically random CSRF protection `state` token.
     */
    fun generateState(byteLength: Int = 24): String {
        val bytes = ByteArray(byteLength.coerceIn(16, 48))
        secureRandom.nextBytes(bytes)
        return urlEncoder.encodeToString(bytes)
    }

    /**
     * Creates a persistable PKCE transaction suitable for saving before launching Custom Tabs.
     */
    fun createPendingAuth(
        redirectUri: String = DEFAULT_ANDROID_REDIRECT_URI,
        nowMillis: Long = System.currentTimeMillis()
    ): PendingPkceAuth = PendingPkceAuth(
        state = generateState(),
        codeVerifier = generateCodeVerifier(),
        redirectUri = redirectUri,
        createdAtMillis = nowMillis
    )

    /**
     * Builds an OAuth2/OIDC Authorization Code + PKCE S256 authorization URL.
     */
    fun buildAuthorizeUrl(
        authorizeEndpoint: String,
        clientId: String,
        redirectUri: String,
        scopes: String,
        state: String,
        codeChallenge: String,
        extraParams: Map<String, String> = emptyMap()
    ): String {
        val params = LinkedHashMap<String, String>()
        params["response_type"] = "code"
        params["client_id"] = clientId
        params["redirect_uri"] = redirectUri
        if (scopes.isNotBlank()) {
            params["scope"] = scopes.trim()
        }
        params["state"] = state
        params["code_challenge"] = codeChallenge
        params["code_challenge_method"] = "S256"
        extraParams.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) {
                params[k] = v
            }
        }

        val queryString = params.entries.joinToString("&") { (k, v) ->
            "${encodeQueryParam(k)}=${encodeQueryParam(v)}"
        }
        val separator = if (authorizeEndpoint.contains('?')) "&" else "?"
        return "$authorizeEndpoint$separator$queryString"
    }

    private fun encodeQueryParam(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
}

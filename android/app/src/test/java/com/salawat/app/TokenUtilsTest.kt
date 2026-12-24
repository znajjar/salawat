package com.salawat.app

import com.salawat.app.auth.AUTH_MODE_OIDC
import com.salawat.app.auth.AuthClientsConfig
import com.salawat.app.auth.AuthConfig
import com.salawat.app.auth.AuthEndpointsConfig
import com.salawat.app.auth.AuthProvider
import com.salawat.app.auth.AuthProviderRegistry
import com.salawat.app.auth.AuthRefreshResult
import com.salawat.app.auth.AuthTokenStore
import com.salawat.app.auth.AuthTokens
import com.salawat.app.auth.PendingPkceAuth
import com.salawat.app.auth.TokenManager
import com.salawat.app.auth.computeTokenExpiryMillis
import com.salawat.app.auth.decodeScopedCachedAuthConfig
import com.salawat.app.auth.isJwtToken
import com.salawat.app.auth.isTokenExpiringSoon
import com.salawat.app.auth.normalizeServerUrl
import com.salawat.app.auth.parseJwtExpiryMillis
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class TokenUtilsTest {

    private fun buildUnsignedJwt(payloadJson: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("""{"alg":"ES256","typ":"JWT"}""".toByteArray(StandardCharsets.UTF_8))
        val payload = encoder.encodeToString(payloadJson.toByteArray(StandardCharsets.UTF_8))
        val sig = encoder.encodeToString("signature-bytes".toByteArray(StandardCharsets.UTF_8))
        return "$header.$payload.$sig"
    }

    private class InMemoryTokenStore(
        private val defaultServerUrl: String = "https://api.example.com"
    ) : AuthTokenStore {
        override var authToken: String? = null
        override var refreshToken: String? = null
        override var tokenExpiresAtMillis: Long? = null
        override var authProviderMode: String? = null
        var cachedAuthConfigJson: String? = null
        var cachedAuthConfigServerUrl: String? = null
        var clearCount: Int = 0

        override var cachedAuthConfig: AuthConfig?
            get() = getCachedAuthConfig(defaultServerUrl)
            set(value) {
                setCachedAuthConfig(defaultServerUrl, value)
            }

        override fun getCachedAuthConfig(serverUrl: String): AuthConfig? {
            return decodeScopedCachedAuthConfig(
                cachedJson = cachedAuthConfigJson,
                cachedServerUrl = cachedAuthConfigServerUrl,
                expectedServerUrl = serverUrl
            )
        }

        override fun setCachedAuthConfig(serverUrl: String, config: AuthConfig?) {
            val normalized = normalizeServerUrl(serverUrl)
            if (config == null || normalized == null) {
                cachedAuthConfigJson = null
                cachedAuthConfigServerUrl = null
            } else {
                cachedAuthConfigJson = config.toJson().toString()
                cachedAuthConfigServerUrl = normalized
            }
        }

        override fun saveTokens(tokens: AuthTokens) {
            authToken = tokens.accessToken
            refreshToken = tokens.refreshToken
            tokenExpiresAtMillis = tokens.expiresAtMillis
            authProviderMode = tokens.providerMode
        }

        override fun clearAuth() {
            clearCount++
            authToken = null
            refreshToken = null
            tokenExpiresAtMillis = null
            authProviderMode = null
        }
    }

    private fun oidcConfig(): AuthConfig = AuthConfig(
        mode = AUTH_MODE_OIDC,
        issuer = "https://auth.example.com",
        clients = AuthClientsConfig(android = "salawat-android"),
        endpoints = AuthEndpointsConfig(
            authorizeUrl = "https://auth.example.com/oauth/authorize",
            tokenUrl = "https://auth.example.com/oauth/token",
            refreshUrl = "https://auth.example.com/api/auth/refresh"
        )
    )

    @Test
    fun detectsJwtVsLegacyHexTokens() {
        val jwt = buildUnsignedJwt("""{"sub":"user-1","exp":1900000000}""")
        val legacyHex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

        assertTrue(isJwtToken(jwt))
        assertFalse(isJwtToken(legacyHex))
        assertFalse(isJwtToken(null))
        assertFalse(isJwtToken(""))
        assertFalse(isJwtToken("only.two"))
        assertFalse(isJwtToken("a..c"))
        assertFalse(isJwtToken("not valid.jwt.token"))
    }

    @Test
    fun parsesJwtExpiryAcrossUnpaddedLengths() {
        val jwt1 = buildUnsignedJwt("""{"sub":"1","exp":1700000000}""")
        val jwt2 = buildUnsignedJwt("""{"sub":"12","exp":1700000001}""")
        val jwt3 = buildUnsignedJwt("""{"sub":"123","exp":1700000002}""")
        val jwtNoExp = buildUnsignedJwt("""{"sub":"123"}""")
        val legacyHex = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"

        assertEquals(1700000000_000L, parseJwtExpiryMillis(jwt1))
        assertEquals(1700000001_000L, parseJwtExpiryMillis(jwt2))
        assertEquals(1700000002_000L, parseJwtExpiryMillis(jwt3))
        assertNull(parseJwtExpiryMillis(jwtNoExp))
        assertNull(parseJwtExpiryMillis(legacyHex))

        val now = 1_000_000L
        assertEquals(now + 900_000L, computeTokenExpiryMillis(jwt1, expiresInSeconds = 900L, nowMillis = now))
        assertEquals(1700000000_000L, computeTokenExpiryMillis(jwt1, expiresInSeconds = null, nowMillis = now))
    }

    @Test
    fun checksExpiryLeewayAndPendingPkceWindow() {
        val now = 1_000_000L
        assertTrue(isTokenExpiringSoon(now + 59_000L, nowMillis = now, leewayMillis = 60_000L))
        assertTrue(isTokenExpiringSoon(now + 60_000L, nowMillis = now, leewayMillis = 60_000L))
        assertFalse(isTokenExpiringSoon(now + 61_000L, nowMillis = now, leewayMillis = 60_000L))
        assertFalse(isTokenExpiringSoon(null, nowMillis = now))

        val pending = PendingPkceAuth(
            state = "s",
            codeVerifier = "v",
            redirectUri = "salawat://auth/callback",
            createdAtMillis = now
        )
        assertFalse(pending.isExpired(nowMillis = now + 5 * 60_000L))
        assertTrue(pending.isExpired(nowMillis = now + 16 * 60_000L))
    }

    @Test
    fun legacyHexTokenSkipsRefreshCompletely() = runBlocking {
        val store = InMemoryTokenStore().apply {
            authToken = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
            refreshToken = null
        }
        val refreshCalls = AtomicInteger(0)
        val fakeProvider = object : AuthProvider {
            override val mode: String = AUTH_MODE_OIDC
            override suspend fun refreshTokens(config: AuthConfig, refreshToken: String): AuthRefreshResult {
                refreshCalls.incrementAndGet()
                return AuthRefreshResult.NotRefreshable
            }
        }
        val manager = TokenManager(
            store = store,
            registry = AuthProviderRegistry(listOf(fakeProvider)),
            configFetcher = { oidcConfig() }
        )

        val valid = manager.getValidAccessToken("https://api.example.com")
        assertEquals(store.authToken, valid)
        assertEquals(0, refreshCalls.get())

        val on401 = manager.refreshOnUnauthorized("https://api.example.com", store.authToken!!)
        assertTrue(on401 is AuthRefreshResult.NotRefreshable)
        assertEquals(0, refreshCalls.get())
        assertEquals(0, store.clearCount)
    }

    @Test
    fun singleFlightRefreshDeduplicatesConcurrent401sAndRotatesTokens() = runBlocking {
        val now = 2_000_000_000L
        val oldJwt = buildUnsignedJwt("""{"sub":"u1","exp":${(now - 5_000L) / 1000L}}""")
        val newJwt = buildUnsignedJwt("""{"sub":"u1","exp":${(now + 900_000L) / 1000L}}""")

        val store = InMemoryTokenStore().apply {
            authToken = oldJwt
            refreshToken = "rt-old"
            tokenExpiresAtMillis = now - 5_000L
            authProviderMode = AUTH_MODE_OIDC
            cachedAuthConfig = null // Also verifies configFetcher fallback & caching!
        }

        val refreshCalls = AtomicInteger(0)
        val configFetchCalls = AtomicInteger(0)
        val fakeProvider = object : AuthProvider {
            override val mode: String = AUTH_MODE_OIDC
            override suspend fun refreshTokens(config: AuthConfig, refreshToken: String): AuthRefreshResult {
                refreshCalls.incrementAndGet()
                delay(50)
                return AuthRefreshResult.Refreshed(
                    AuthTokens(
                        accessToken = newJwt,
                        refreshToken = "rt-rotated",
                        expiresAtMillis = now + 900_000L,
                        providerMode = AUTH_MODE_OIDC
                    )
                )
            }
        }

        val manager = TokenManager(
            store = store,
            registry = AuthProviderRegistry(listOf(fakeProvider)),
            configFetcher = {
                configFetchCalls.incrementAndGet()
                oidcConfig()
            },
            clockMillis = { now }
        )

        val results = (1..5).map {
            async { manager.refreshOnUnauthorized("https://api.example.com", oldJwt) }
        }.awaitAll()

        assertEquals(1, refreshCalls.get())
        assertEquals(1, configFetchCalls.get())
        assertTrue(results.all { it is AuthRefreshResult.Refreshed && it.tokens.accessToken == newJwt })
        assertEquals(newJwt, store.authToken)
        assertEquals("rt-rotated", store.refreshToken)
        assertEquals(oidcConfig(), store.cachedAuthConfig)
    }

    @Test
    fun transientRefreshErrorPreservesSessionWhileExplicit401ClearsIt() = runBlocking {
        val now = 2_000_000_000L
        val expiringJwt = buildUnsignedJwt("""{"sub":"u1","exp":${(now + 10_000L) / 1000L}}""")
        val store = InMemoryTokenStore().apply {
            authToken = expiringJwt
            refreshToken = "rt-1"
            tokenExpiresAtMillis = now + 10_000L
            authProviderMode = AUTH_MODE_OIDC
            cachedAuthConfig = oidcConfig()
        }

        var nextResult: AuthRefreshResult = AuthRefreshResult.TransientError("503 upstream", 503)
        val fakeProvider = object : AuthProvider {
            override val mode: String = AUTH_MODE_OIDC
            override suspend fun refreshTokens(config: AuthConfig, refreshToken: String): AuthRefreshResult =
                nextResult
        }

        val manager = TokenManager(
            store = store,
            registry = AuthProviderRegistry(listOf(fakeProvider)),
            clockMillis = { now }
        )

        // 1. Transient 503 MUST NOT clear SessionStore
        val transient = manager.refreshOnUnauthorized("https://api.example.com", expiringJwt)
        assertTrue(transient is AuthRefreshResult.TransientError)
        assertEquals(0, store.clearCount)
        assertEquals(expiringJwt, store.authToken)
        assertEquals("rt-1", store.refreshToken)

        // 2. Explicit 401 from refresh_url MUST clear SessionStore
        nextResult = AuthRefreshResult.SessionExpired(401, "Refresh token revoked")
        val expired = manager.refreshOnUnauthorized("https://api.example.com", expiringJwt)
        assertTrue(expired is AuthRefreshResult.SessionExpired)
        assertEquals(1, store.clearCount)
        assertNull(store.authToken)
        assertNull(store.refreshToken)
    }

    @Test
    fun tokenManagerIgnoresCachedAuthConfigFromDifferentServerUrl() = runBlocking {
        val now = 2_000_000_000L
        val oldJwt = buildUnsignedJwt("""{"sub":"u1","exp":${(now - 5_000L) / 1000L}}""")
        val newJwt = buildUnsignedJwt("""{"sub":"u1","exp":${(now + 900_000L) / 1000L}}""")

        val serverAConfig = AuthConfig(
            mode = AUTH_MODE_OIDC,
            issuer = "https://idp-a.example.com",
            clients = AuthClientsConfig(android = "salawat-android"),
            endpoints = AuthEndpointsConfig(
                authorizeUrl = "https://idp-a.example.com/oauth/authorize",
                tokenUrl = "https://idp-a.example.com/oauth/token",
                refreshUrl = "https://idp-a.example.com/api/auth/refresh"
            )
        )
        val serverBConfig = AuthConfig(
            mode = AUTH_MODE_OIDC,
            issuer = "https://idp-b.example.com",
            clients = AuthClientsConfig(android = "salawat-android"),
            endpoints = AuthEndpointsConfig(
                authorizeUrl = "https://idp-b.example.com/oauth/authorize",
                tokenUrl = "https://idp-b.example.com/oauth/token",
                refreshUrl = "https://idp-b.example.com/api/auth/refresh"
            )
        )

        val store = InMemoryTokenStore(defaultServerUrl = "https://api-b.example.com").apply {
            authToken = oldJwt
            refreshToken = "rt-1"
            tokenExpiresAtMillis = now - 5_000L
            authProviderMode = AUTH_MODE_OIDC
            // Stale cache belongs to Server A, NOT Server B
            setCachedAuthConfig("https://api-a.example.com", serverAConfig)
        }

        var usedIssuer: String? = null
        val fetchedUrls = mutableListOf<String>()
        val fakeProvider = object : AuthProvider {
            override val mode: String = AUTH_MODE_OIDC
            override suspend fun refreshTokens(config: AuthConfig, refreshToken: String): AuthRefreshResult {
                usedIssuer = config.issuer
                return AuthRefreshResult.Refreshed(
                    AuthTokens(
                        accessToken = newJwt,
                        refreshToken = "rt-2",
                        expiresAtMillis = now + 900_000L,
                        providerMode = AUTH_MODE_OIDC
                    )
                )
            }
        }

        val manager = TokenManager(
            store = store,
            registry = AuthProviderRegistry(listOf(fakeProvider)),
            configFetcher = { url ->
                fetchedUrls.add(url)
                serverBConfig
            },
            clockMillis = { now }
        )

        val result = manager.refreshOnUnauthorized("https://api-b.example.com", oldJwt)
        assertTrue(result is AuthRefreshResult.Refreshed)
        assertEquals(listOf("https://api-b.example.com"), fetchedUrls)
        assertEquals("https://idp-b.example.com", usedIssuer)
        assertEquals(serverBConfig, store.getCachedAuthConfig("https://api-b.example.com"))
        assertNull(store.getCachedAuthConfig("https://api-a.example.com"))
    }

    @Test
    fun tokenManagerForwardsWorkerHttpClientToConfigFetchAndProviderRefresh() = runBlocking {
        val now = 2_000_000_000L
        val oldJwt = buildUnsignedJwt("""{"sub":"u1","exp":${(now - 5_000L) / 1000L}}""")
        val newJwt = buildUnsignedJwt("""{"sub":"u1","exp":${(now + 900_000L) / 1000L}}""")
        val workerClient = OkHttpClient.Builder().build()

        val store = InMemoryTokenStore().apply {
            authToken = oldJwt
            refreshToken = "rt-old"
            tokenExpiresAtMillis = now - 5_000L
            authProviderMode = AUTH_MODE_OIDC
            cachedAuthConfig = null
        }

        var configClientSeen: OkHttpClient? = null
        var refreshClientSeen: OkHttpClient? = null
        val fakeProvider = object : AuthProvider {
            override val mode: String = AUTH_MODE_OIDC
            override suspend fun refreshTokens(
                config: AuthConfig,
                refreshToken: String,
                httpClient: OkHttpClient?
            ): AuthRefreshResult {
                refreshClientSeen = httpClient
                return AuthRefreshResult.Refreshed(
                    AuthTokens(
                        accessToken = newJwt,
                        refreshToken = "rt-new",
                        expiresAtMillis = now + 900_000L,
                        providerMode = AUTH_MODE_OIDC
                    )
                )
            }
        }

        val manager = TokenManager(
            store = store,
            registry = AuthProviderRegistry(listOf(fakeProvider)),
            configFetcherWithClient = { _, client ->
                configClientSeen = client
                oidcConfig()
            },
            clockMillis = { now }
        )

        val refreshedToken = manager.getValidAccessToken(
            baseUrl = "https://api.example.com",
            fallbackToken = oldJwt,
            httpClient = workerClient
        )

        assertEquals(newJwt, refreshedToken)
        assertSame(workerClient, configClientSeen)
        assertSame(workerClient, refreshClientSeen)
        assertEquals("rt-new", store.refreshToken)
    }
}

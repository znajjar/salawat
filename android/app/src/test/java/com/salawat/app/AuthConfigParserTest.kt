package com.salawat.app

import com.salawat.app.auth.AUTH_MODE_BUILTIN
import com.salawat.app.auth.AUTH_MODE_OIDC
import com.salawat.app.auth.AuthConfig
import com.salawat.app.auth.AuthProvider
import com.salawat.app.auth.AuthProviderRegistry
import com.salawat.app.auth.BuiltinGoogleAuthProvider
import com.salawat.app.auth.ExternalOidcAuthProvider
import com.salawat.app.auth.TOKEN_FORMAT_FORM
import com.salawat.app.auth.TOKEN_FORMAT_JSON
import com.salawat.app.auth.decodeScopedCachedAuthConfig
import com.salawat.app.auth.formatConfigLoadError
import com.salawat.app.auth.normalizeServerUrl
import com.salawat.app.data.ApiException
import com.salawat.app.data.ServerConfig
import com.salawat.app.data.User
import java.net.ConnectException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthConfigParserTest {

    @Test
    fun parsesFullOidcConfigContractAndRoundTrips() {
        val raw = JSONObject(
            """
            {
              "google_auth_enabled": true,
              "google_client_id": "123456.apps.googleusercontent.com",
              "dev_auth_enabled": false,
              "public_base_url": "https://api.example.com",
              "auth_base_url": "https://auth.example.com",
              "auth_client_id": "salawat-web",
              "auth": {
                "mode": "oidc",
                "provider_name": "Single Sign-On",
                "issuer": "https://auth.example.com",
                "scopes": "openid profile email",
                "google_client_id": "789012.apps.googleusercontent.com",
                "clients": {
                  "web": "salawat-web",
                  "android": "salawat-android"
                },
                "endpoints": {
                  "authorize_url": "https://auth.example.com/oauth/authorize",
                  "token_url": "https://auth.example.com/oauth/token",
                  "refresh_url": "https://auth.example.com/api/auth/refresh",
                  "logout_url": "https://auth.example.com/api/auth/logout",
                  "handoff_url": "https://auth.example.com/api/handoff",
                  "session_check_url": "https://auth.example.com/api/session",
                  "session_token_url": "https://auth.example.com/api/session/token",
                  "native_google_url": "https://auth.example.com/api/auth/google",
                  "native_login_url": "https://auth.example.com/api/auth/login",
                  "native_register_url": "https://auth.example.com/api/auth/register",
                  "account_url": "https://auth.example.com/account"
                },
                "protocol": {
                  "token_request_format": "form",
                  "refresh_request_format": "json"
                },
                "features": {
                  "pkce_web": true,
                  "pkce_android": true,
                  "pwa_handoff": true,
                  "cookie_sso": true,
                  "native_google": true,
                  "native_password": true,
                  "native_register": true,
                  "builtin_google": true,
                  "dev_auth": false
                }
              }
            }
            """.trimIndent()
        )

        val config = ServerConfig.fromJson(raw, fallbackBaseUrl = "https://fallback.example.com")
        assertTrue(config.googleAuthEnabled)
        assertFalse(config.devAuthEnabled)
        assertEquals("https://api.example.com", config.publicBaseUrl)
        assertEquals("123456.apps.googleusercontent.com", config.googleClientId)
        assertEquals("https://auth.example.com", config.authBaseUrl)
        assertEquals("salawat-web", config.authClientId)

        val auth = config.auth
        assertTrue(auth.isOidc)
        assertFalse(auth.isBuiltin)
        assertEquals("Single Sign-On", auth.providerName)
        assertEquals("https://auth.example.com", auth.issuer)
        assertEquals("789012.apps.googleusercontent.com", auth.googleClientId)
        assertEquals("salawat-web", auth.clients.web)
        assertEquals("salawat-android", auth.clients.android)
        assertEquals("https://auth.example.com/oauth/authorize", auth.endpoints.authorizeUrl)
        assertEquals("https://auth.example.com/oauth/token", auth.endpoints.tokenUrl)
        assertEquals("https://auth.example.com/api/auth/refresh", auth.endpoints.refreshUrl)
        assertEquals("https://auth.example.com/api/auth/logout", auth.endpoints.logoutUrl)
        assertEquals("https://auth.example.com/api/handoff", auth.endpoints.handoffUrl)
        assertEquals("https://auth.example.com/api/auth/google", auth.endpoints.nativeGoogleUrl)
        assertEquals("https://auth.example.com/api/auth/login", auth.endpoints.nativeLoginUrl)
        assertEquals("https://auth.example.com/api/auth/register", auth.endpoints.nativeRegisterUrl)
        assertEquals("https://auth.example.com/account", auth.endpoints.accountUrl)
        assertEquals(TOKEN_FORMAT_FORM, auth.protocol.tokenRequestFormat)
        assertEquals(TOKEN_FORMAT_JSON, auth.protocol.refreshRequestFormat)
        assertFalse(auth.protocol.isTokenRequestJson)
        assertTrue(auth.protocol.isRefreshRequestJson)
        assertTrue(auth.features.pkceAndroid)
        assertTrue(auth.features.nativeGoogle)
        assertTrue(auth.features.nativePassword)
        assertTrue(auth.features.nativeRegister)
        assertFalse(auth.features.devAuth)

        // Verify JSON cache serialization round-trip preserves every field
        val roundTripped = AuthConfig.fromJson(auth.toJson())
        assertEquals(auth, roundTripped)
    }

    @Test
    fun parsesLegacyConfigWithoutAuthObjectAsBuiltin() {
        val legacyRaw = JSONObject(
            """
            {
              "google_auth_enabled": true,
              "google_client_id": "legacy-client.apps.googleusercontent.com",
              "dev_auth_enabled": true,
              "public_base_url": "https://legacy.example.com"
            }
            """.trimIndent()
        )

        val config = ServerConfig.fromJson(legacyRaw)
        assertTrue(config.googleAuthEnabled)
        assertTrue(config.devAuthEnabled)
        assertNull(config.authBaseUrl)
        assertNull(config.authClientId)

        val auth = config.auth
        assertEquals(AUTH_MODE_BUILTIN, auth.mode)
        assertTrue(auth.isBuiltin)
        assertFalse(auth.isOidc)
        assertNull(auth.issuer)
        assertNull(auth.clients.android)
        assertNull(auth.endpoints.authorizeUrl)
        assertEquals("legacy-client.apps.googleusercontent.com", auth.googleClientId)
        assertTrue(auth.features.builtinGoogle)
        assertTrue(auth.features.devAuth)
        assertFalse(auth.features.pkceAndroid)
        assertFalse(auth.features.nativeGoogle)
    }

    @Test
    fun infersStandardOidcRefreshFormatWhenRefreshMatchesTokenUrl() {
        val genericOidc = JSONObject(
            """
            {
              "mode": "oidc",
              "provider_name": "Keycloak",
              "issuer": "https://idp.example.com/realms/main",
              "clients": { "android": "salawat-android" },
              "endpoints": {
                "authorize_url": "https://idp.example.com/realms/main/protocol/openid-connect/auth",
                "token_url": "https://idp.example.com/realms/main/protocol/openid-connect/token"
              }
            }
            """.trimIndent()
        )

        val auth = AuthConfig.fromJson(genericOidc)
        assertTrue(auth.isOidc)
        assertEquals(auth.endpoints.tokenUrl, auth.effectiveRefreshUrl)
        assertEquals(TOKEN_FORMAT_FORM, auth.protocol.tokenRequestFormat)
        assertEquals(TOKEN_FORMAT_FORM, auth.protocol.refreshRequestFormat)
        assertTrue(auth.features.pkceAndroid)
        assertFalse(auth.features.nativeGoogle)
        assertFalse(auth.features.nativePassword)
        assertFalse(auth.features.nativeRegister)
    }

    @Test
    fun parsesUserWithAndWithoutOptionalRoleFields() {
        val legacyUser = User.fromJson(
            JSONObject(
                """
                {
                  "id": "u-1",
                  "email": "user@example.com",
                  "display_name": "Zaid",
                  "avatar_url": null
                }
                """.trimIndent()
            )
        )
        assertEquals("u-1", legacyUser.id)
        assertEquals("Zaid", legacyUser.displayName)
        assertNull(legacyUser.avatarUrl)
        assertNull(legacyUser.role)
        assertNull(legacyUser.isOwner)

        val externalUser = User.fromJson(
            JSONObject(
                """
                {
                  "id": "u-2",
                  "email": "owner@example.com",
                  "display_name": "Amina",
                  "avatar_url": "https://example.com/a.svg",
                  "role": "admin",
                  "is_owner": true
                }
                """.trimIndent()
            )
        )
        assertEquals("admin", externalUser.role)
        assertEquals(true, externalUser.isOwner)
    }

    @Test
    fun resolvesBuiltInOidcAndCustomProvidersInRegistry() {
        val registry = AuthProviderRegistry()
        assertTrue(registry.registeredModes().contains(AUTH_MODE_BUILTIN))
        assertTrue(registry.registeredModes().contains(AUTH_MODE_OIDC))

        val builtinProvider = registry.resolve(AuthConfig(mode = AUTH_MODE_BUILTIN))
        assertTrue(builtinProvider is BuiltinGoogleAuthProvider)

        val oidcProvider = registry.resolve(AuthConfig(mode = AUTH_MODE_OIDC))
        assertTrue(oidcProvider is ExternalOidcAuthProvider)

        val fallbackProvider = registry.resolve(null)
        assertTrue(fallbackProvider is BuiltinGoogleAuthProvider)

        // Custom developer provider plug-in test
        val customProvider = object : AuthProvider {
            override val mode: String = "custom-sso"
        }
        registry.register(customProvider)
        assertSame(customProvider, registry.resolve(AuthConfig(mode = "custom-sso")))
        assertNotNull(registry.get("CUSTOM-SSO"))
    }

    @Test
    fun normalizesServerUrlsForCacheScoping() {
        assertEquals(
            "https://api.example.com",
            normalizeServerUrl("  HTTPS://API.EXAMPLE.COM///  ")
        )
        assertEquals(
            "https://api.example.com:8443/Salawat",
            normalizeServerUrl("https://API.Example.com:8443/Salawat/")
        )
        assertEquals(
            "http://10.0.2.2:8080",
            normalizeServerUrl("http://10.0.2.2:8080/")
        )
        assertNull(normalizeServerUrl(null))
        assertNull(normalizeServerUrl("   "))
    }

    @Test
    fun decodesCachedAuthConfigOnlyWhenServerUrlMatches() {
        val oidc = AuthConfig(
            mode = AUTH_MODE_OIDC,
            providerName = "SSO",
            issuer = "https://idp.example.com"
        )
        val rawJson = oidc.toJson().toString()

        // Exact & normalized match succeeds
        assertEquals(
            oidc,
            decodeScopedCachedAuthConfig(
                cachedJson = rawJson,
                cachedServerUrl = "https://api.example.com/",
                expectedServerUrl = "HTTPS://API.EXAMPLE.COM"
            )
        )

        // Different server URL is rejected
        assertNull(
            decodeScopedCachedAuthConfig(
                cachedJson = rawJson,
                cachedServerUrl = "https://api-a.example.com",
                expectedServerUrl = "https://api-b.example.com"
            )
        )
        assertNull(
            decodeScopedCachedAuthConfig(
                cachedJson = rawJson,
                cachedServerUrl = "https://api.example.com",
                expectedServerUrl = "http://10.0.2.2:8080"
            )
        )

        // Legacy unscoped cache (missing stored server URL) is rejected
        assertNull(
            decodeScopedCachedAuthConfig(
                cachedJson = rawJson,
                cachedServerUrl = null,
                expectedServerUrl = "https://api.example.com"
            )
        )
        assertNull(
            decodeScopedCachedAuthConfig(
                cachedJson = rawJson,
                cachedServerUrl = "  ",
                expectedServerUrl = "https://api.example.com"
            )
        )

        // Malformed JSON is rejected safely
        assertNull(
            decodeScopedCachedAuthConfig(
                cachedJson = "{not-valid-json",
                cachedServerUrl = "https://api.example.com",
                expectedServerUrl = "https://api.example.com"
            )
        )
    }

    @Test
    fun formatsConfigLoadErrorsWithServerContext() {
        val apiMsg = formatConfigLoadError(
            serverUrl = "https://api.example.com/",
            error = ApiException(503, "Service unavailable")
        )
        assertTrue(apiMsg.contains("https://api.example.com"))
        assertTrue(apiMsg.contains("Service unavailable"))

        val connectMsg = formatConfigLoadError(
            serverUrl = "https://api.example.com",
            error = ConnectException("Connection refused")
        )
        assertTrue(connectMsg.contains("https://api.example.com"))
        assertTrue(connectMsg.contains("Connection refused"))

        val emptyDetailMsg = formatConfigLoadError(
            serverUrl = "https://api.example.com",
            error = RuntimeException()
        )
        assertTrue(emptyDetailMsg.contains("https://api.example.com"))
        assertFalse(emptyDetailMsg.contains("()"))
    }
}

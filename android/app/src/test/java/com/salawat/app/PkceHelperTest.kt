package com.salawat.app

import com.salawat.app.auth.ALT_ANDROID_REDIRECT_URI
import com.salawat.app.auth.DEFAULT_ANDROID_REDIRECT_URI
import com.salawat.app.auth.PkceHelper
import com.salawat.app.auth.isAuthCallbackUrl
import com.salawat.app.auth.parseAuthCallbackUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class PkceHelperTest {

    @Test
    fun computesRfc7636AppendixBS256Vector() {
        // Official RFC 7636 Appendix B test vector
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, PkceHelper.computeCodeChallenge(verifier))
    }

    @Test
    fun generatesUrlSafeVerifierWithinLengthBounds() {
        val v1 = PkceHelper.generateCodeVerifier()
        val v2 = PkceHelper.generateCodeVerifier()
        assertTrue("Verifier length should be 43..64, was ${v1.length}", v1.length in 43..64)
        assertNotEquals(v1, v2)
        val urlSafeRegex = Regex("^[A-Za-z0-9_-]+$")
        assertTrue(urlSafeRegex.matches(v1))
        assertTrue(urlSafeRegex.matches(v2))

        val minVerifier = PkceHelper.generateCodeVerifier(byteLength = 32)
        assertEquals(43, minVerifier.length)
        assertTrue(urlSafeRegex.matches(minVerifier))
    }

    @Test
    fun generatesRandomUrlSafeState() {
        val s1 = PkceHelper.generateState()
        val s2 = PkceHelper.generateState()
        assertTrue(s1.length >= 22)
        assertNotEquals(s1, s2)
        assertFalse(s1.contains('='))
        assertFalse(s1.contains('+'))
        assertFalse(s1.contains('/'))
    }

    @Test
    fun buildsAuthorizeUrlWithPkceParameters() {
        val url = PkceHelper.buildAuthorizeUrl(
            authorizeEndpoint = "https://auth.example.com/oauth/authorize",
            clientId = "salawat-android",
            redirectUri = DEFAULT_ANDROID_REDIRECT_URI,
            scopes = "openid profile email",
            state = "state-123",
            codeChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        )
        val uri = URI(url)
        assertEquals("https", uri.scheme)
        assertEquals("auth.example.com", uri.host)
        assertEquals("/oauth/authorize", uri.path)
        assertTrue(url.contains("response_type=code"))
        assertTrue(url.contains("client_id=salawat-android"))
        assertTrue(url.contains("redirect_uri=salawat%3A%2F%2Fauth%2Fcallback"))
        assertTrue(url.contains("scope=openid%20profile%20email"))
        assertTrue(url.contains("state=state-123"))
        assertTrue(url.contains("code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"))
        assertTrue(url.contains("code_challenge_method=S256"))
    }

    @Test
    fun appendsWithAmpersandWhenEndpointAlreadyHasQuery() {
        val url = PkceHelper.buildAuthorizeUrl(
            authorizeEndpoint = "https://auth.example.com/oauth/authorize?prompt=login",
            clientId = "salawat-android",
            redirectUri = DEFAULT_ANDROID_REDIRECT_URI,
            scopes = "openid",
            state = "abc",
            codeChallenge = "xyz"
        )
        assertTrue(url.startsWith("https://auth.example.com/oauth/authorize?prompt=login&"))
        assertEquals(1, url.count { it == '?' })
    }

    @Test
    fun parsesPrimaryAndAlternateAuthCallbackUris() {
        val primary = parseAuthCallbackUrl("salawat://auth/callback?code=auth_code_1&state=st_1")
        assertNotNull(primary)
        assertEquals("auth_code_1", primary?.code)
        assertEquals("st_1", primary?.state)
        assertNull(primary?.error)
        assertEquals(DEFAULT_ANDROID_REDIRECT_URI, primary?.redirectUri)
        assertTrue(isAuthCallbackUrl("salawat://auth/callback?code=1&state=2"))

        val alt = parseAuthCallbackUrl("com.salawat.app://auth/callback?code=code_2&state=st_2")
        assertNotNull(alt)
        assertEquals("code_2", alt?.code)
        assertEquals("st_2", alt?.state)
        assertEquals(ALT_ANDROID_REDIRECT_URI, alt?.redirectUri)
    }

    @Test
    fun parsesErrorCallbackAndIgnoresInviteDeepLinks() {
        val err = parseAuthCallbackUrl(
            "salawat://auth/callback?error=access_denied&error_description=User%20cancelled"
        )
        assertNotNull(err)
        assertNull(err?.code)
        assertEquals("access_denied", err?.error)
        assertEquals("User cancelled", err?.errorDescription)

        // Invite links MUST NOT be intercepted as auth callbacks
        assertFalse(isAuthCallbackUrl("salawat://join?code=AB12CD34"))
        assertNull(parseAuthCallbackUrl("https://api.example.com/join/AB12CD34"))
    }
}

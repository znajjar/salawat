package com.salawat.app

import com.salawat.app.util.InviteLinkParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InviteLinkParserTest {
    @Test
    fun parsesCustomDeepLinkWithEncodedServer() {
        val parsed = InviteLinkParser.parse(
            "salawat://join?code=ab12cd34&server=http%3A%2F%2F192.168.1.50%3A8080"
        )
        assertEquals("AB12CD34", parsed?.code)
        assertEquals("http://192.168.1.50:8080", parsed?.serverUrl)
    }

    @Test
    fun parsesWebJoinUrl() {
        val parsed = InviteLinkParser.parse("https://salawat.example.com/join/xy99zz11")
        assertEquals("XY99ZZ11", parsed?.code)
        assertEquals("https://salawat.example.com", parsed?.serverUrl)
    }

    @Test
    fun parsesRawCode() {
        val parsed = InviteLinkParser.parse("  k7m9p2q4  ")
        assertEquals("K7M9P2Q4", parsed?.code)
        assertNull(parsed?.serverUrl)
    }

    @Test
    fun rejectsBlankOrInvalidInput() {
        assertNull(InviteLinkParser.parse("   "))
        assertNull(InviteLinkParser.parse("salawat://join"))
    }
}

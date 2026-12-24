package com.salawat.app

import com.salawat.app.data.GroupRole
import com.salawat.app.util.InviteLinkParser
import com.salawat.app.util.formatInviteInvalidReason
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

    @Test
    fun parsesOptionalRoleHintFromDeepLinkAndWebUrl() {
        val deepSpec = InviteLinkParser.parse("salawat://join?code=abcd1234&role=spectator")
        assertEquals("ABCD1234", deepSpec?.code)
        assertEquals(GroupRole.SPECTATOR, deepSpec?.roleHint)

        val webSpec = InviteLinkParser.parse("https://hudhud.znajjar.dev/join/xy99zz11?role=spectator")
        assertEquals("XY99ZZ11", webSpec?.code)
        assertEquals("https://hudhud.znajjar.dev", webSpec?.serverUrl)
        assertEquals(GroupRole.SPECTATOR, webSpec?.roleHint)

        val memberLink = InviteLinkParser.parse("salawat://join?code=abcd1234&role=member")
        assertEquals(GroupRole.MEMBER, memberLink?.roleHint)

        // Admin or invalid role hints are safely ignored
        val adminHint = InviteLinkParser.parse("salawat://join?code=abcd1234&role=admin")
        assertNull(adminHint?.roleHint)
    }

    @Test
    fun formatsBackendInviteInvalidReasonsIntoFriendlyCopy() {
        assertEquals(
            "This invite link has expired. Ask the group admin to generate a new one.",
            formatInviteInvalidReason("expired")
        )
        assertEquals(
            "This invite link was revoked by the group admin.",
            formatInviteInvalidReason("REVOKED")
        )
        assertEquals(
            "This invite link has reached its maximum number of uses.",
            formatInviteInvalidReason("max_uses")
        )
        assertEquals(
            "This invite link is no longer active.",
            formatInviteInvalidReason(null)
        )
        assertEquals(
            "This invite link is no longer active.",
            formatInviteInvalidReason("unknown_reason")
        )
    }
}

package com.salawat.app

import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.DecayCurve
import com.salawat.app.data.GroupDetail
import com.salawat.app.data.GroupMember
import com.salawat.app.data.GroupScoringConfig
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.MemberLocation
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.util.buildLeaveGroupDialogCopy
import com.salawat.app.util.canKickMember
import com.salawat.app.util.findNextAdminCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupMembershipActionsTest {
    private val sampleRule = PrayerScoringRule(100, 20, 15, DecayCurve.Linear)
    private val sampleScoring = GroupScoringConfig(sampleRule, sampleRule, sampleRule, sampleRule, sampleRule, 0)
    private val sampleLoc = MemberLocation(
        usesGroupDefault = true,
        latitude = 31.95,
        longitude = 35.945,
        timezone = "Asia/Amman",
        calculationMethod = CalculationMethodOption.JORDAN_AWQAF,
        madhab = MadhabOption.SHAFI
    )

    private fun member(id: String, name: String, role: String = "member", joinedAt: String) = GroupMember(
        userId = id,
        displayName = name,
        email = null,
        avatarUrl = null,
        role = role,
        joinedAt = joinedAt,
        timezone = "Asia/Amman",
        hasCustomLocation = false
    )

    private fun group(myRole: String, members: List<GroupMember>) = GroupDetail(
        id = "g1",
        name = "Siblings",
        latitude = 31.95,
        longitude = 35.945,
        timezone = "Asia/Amman",
        calculationMethod = CalculationMethodOption.JORDAN_AWQAF,
        madhab = MadhabOption.SHAFI,
        scoringConfig = sampleScoring,
        myRole = myRole,
        myLocation = sampleLoc,
        members = members
    )

    @Test
    fun onlyAdminCanKickOtherNonAdminMembers() {
        val admin = member("u1", "Omar", "admin", "2026-12-01T08:00:00Z")
        val zaid = member("u2", "Zaid", "member", "2026-12-02T08:00:00Z")
        val layla = member("u3", "Layla", "member", "2026-12-03T08:00:00Z")

        val adminGroup = group("admin", listOf(admin, zaid, layla))
        assertFalse(canKickMember(adminGroup, "u1", admin))
        assertTrue(canKickMember(adminGroup, "u1", zaid))
        assertTrue(canKickMember(adminGroup, "u1", layla))

        val memberGroup = group("member", listOf(admin, zaid, layla))
        assertFalse(canKickMember(memberGroup, "u2", admin))
        assertFalse(canKickMember(memberGroup, "u2", layla))
    }

    @Test
    fun adminLeavingWithOtherMembersSelectsEarliestJoinedForHandoff() {
        val admin = member("u1", "Omar", "admin", "2026-12-01T08:00:00Z")
        val zaid = member("u2", "Zaid", "member", "2026-12-02T08:00:00Z")
        val layla = member("u3", "Layla", "member", "2026-12-03T08:00:00Z")

        val adminGroup = group("admin", listOf(admin, layla, zaid))
        assertEquals("u2", findNextAdminCandidate(adminGroup, "u1")?.userId)

        val copy = buildLeaveGroupDialogCopy(adminGroup, "u1")
        assertFalse(copy.willDeleteGroup)
        assertEquals("Zaid", copy.nextAdminName)
        assertTrue(copy.body.contains("transfer admin privileges to Zaid"))
    }

    @Test
    fun soleMemberLeavingTriggersDeleteConfirmationCopy() {
        val admin = member("u1", "Omar", "admin", "2026-12-01T08:00:00Z")
        val soloGroup = group("admin", listOf(admin))

        val copy = buildLeaveGroupDialogCopy(soloGroup, "u1")
        assertTrue(copy.willDeleteGroup)
        assertEquals("Leave & Delete", copy.confirmLabel)
        assertNull(copy.nextAdminName)
    }

    @Test
    fun regularMemberLeavingGetsStandardCopy() {
        val admin = member("u1", "Omar", "admin", "2026-12-01T08:00:00Z")
        val zaid = member("u2", "Zaid", "member", "2026-12-02T08:00:00Z")
        val memberGroup = group("member", listOf(admin, zaid))

        val copy = buildLeaveGroupDialogCopy(memberGroup, "u2")
        assertFalse(copy.willDeleteGroup)
        assertEquals("Leave Group", copy.confirmLabel)
        assertNull(copy.nextAdminName)
    }
}

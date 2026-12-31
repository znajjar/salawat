package com.salawat.app

import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.DecayCurve
import com.salawat.app.data.GroupDetail
import com.salawat.app.data.GroupMember
import com.salawat.app.data.GroupRole
import com.salawat.app.data.GroupScoringConfig
import com.salawat.app.data.GroupSummary
import com.salawat.app.data.InvitePreview
import com.salawat.app.data.InviteResponse
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.SpectatorAlertGroup
import com.salawat.app.data.SpectatorAlertParticipant
import com.salawat.app.data.UserLocation
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME_ENABLED
import com.salawat.app.notifications.DEFAULT_REMINDER_MINUTES
import com.salawat.app.ui.MainTab
import com.salawat.app.util.canChangeMemberRole
import com.salawat.app.util.coerceActiveTab
import com.salawat.app.util.filterCompetingMembers
import com.salawat.app.util.formatGroupRoleLabel
import com.salawat.app.util.isPureSpectator
import com.salawat.app.util.nextToggleRole
import com.salawat.app.util.partitionGroupMembers
import com.salawat.app.util.resolveSpectatorAlertGroup
import com.salawat.app.util.shouldShowPersonalTrackingSettings
import com.salawat.app.util.syncGroupsWithDetail
import com.salawat.app.util.visibleMainTabs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpectatorModePolicyTest {

    private val sampleLocation = UserLocation(
        latitude = 31.95,
        longitude = 35.945,
        timezone = "Asia/Amman",
        calculationMethod = CalculationMethodOption.JORDAN_AWQAF,
        madhab = MadhabOption.SHAFI
    )

    private val sampleRule = PrayerScoringRule(100, 20, 15, DecayCurve.Linear)
    private val sampleScoring = GroupScoringConfig(sampleRule, sampleRule, sampleRule, sampleRule, sampleRule, 0)

    private fun summary(id: String, role: String, memberCount: Int = 2, spectatorCount: Int = 1) = GroupSummary(
        id = id,
        name = "Group $id",
        role = role,
        memberCount = memberCount,
        timezone = "Asia/Amman",
        spectatorCount = spectatorCount
    )

    private fun member(id: String, name: String, role: String, joinedAt: String = "2026-12-01T08:00:00Z") = GroupMember(
        userId = id,
        displayName = name,
        email = null,
        avatarUrl = null,
        role = role,
        joinedAt = joinedAt,
        timezone = if (role == "spectator") null else "Asia/Amman"
    )

    @Test
    fun pureSpectatorPolicyHandlesSoloAllSpectatorMixedLocationAndOptIn() {
        // 0-group solo users remain in full mode so standalone tracking works
        assertFalse(isPureSpectator(emptyList(), userLocation = null, hasOptedIntoTracking = false))

        // All spectator groups with no location & no opt-in -> pure spectator
        val spectatorGroups = listOf(summary("g1", "spectator"), summary("g2", "spectator"))
        assertTrue(isPureSpectator(spectatorGroups, userLocation = null, hasOptedIntoTracking = false))

        // Configured personal location disables pure spectator mode
        assertFalse(isPureSpectator(spectatorGroups, userLocation = sampleLocation, hasOptedIntoTracking = false))

        // Explicit opt-in disables pure spectator mode even before location is saved
        assertFalse(isPureSpectator(spectatorGroups, userLocation = null, hasOptedIntoTracking = true))

        // Mixed-role (member + spectator, or admin + spectator) -> full mode
        assertFalse(
            isPureSpectator(
                listOf(summary("g1", "member"), summary("g2", "spectator")),
                userLocation = null,
                hasOptedIntoTracking = false
            )
        )
        assertFalse(
            isPureSpectator(
                listOf(summary("g1", "admin"), summary("g2", "spectator")),
                userLocation = null,
                hasOptedIntoTracking = false
            )
        )
    }

    @Test
    fun visibleTabsCoercionAndPersonalSettingsGateMatchRoleMode() {
        assertEquals(listOf(MainTab.LEADERBOARD, MainTab.SETTINGS), visibleMainTabs(isPureSpectator = true))
        assertEquals(
            listOf(MainTab.TODAY, MainTab.LEADERBOARD, MainTab.SETTINGS),
            visibleMainTabs(isPureSpectator = false)
        )

        assertEquals(MainTab.LEADERBOARD, coerceActiveTab(MainTab.TODAY, isPureSpectator = true))
        assertEquals(MainTab.LEADERBOARD, coerceActiveTab(MainTab.LEADERBOARD, isPureSpectator = true))
        assertEquals(MainTab.SETTINGS, coerceActiveTab(MainTab.SETTINGS, isPureSpectator = true))

        assertEquals(MainTab.TODAY, coerceActiveTab(MainTab.TODAY, isPureSpectator = false))
        assertFalse(shouldShowPersonalTrackingSettings(isPureSpectator = true))
        assertTrue(shouldShowPersonalTrackingSettings(isPureSpectator = false))
    }

    @Test
    fun filtersAndPartitionsCompetingMembersVsSpectators() {
        val admin = member("u1", "Omar", "admin")
        val sibling = member("u2", "Zaid", "member")
        val mom = member("u3", "Mom", "spectator")
        val dad = member("u4", "Dad", "spectator")

        val all = listOf(admin, sibling, mom, dad)
        val competing = filterCompetingMembers(all)
        assertEquals(listOf("u1", "u2"), competing.map { it.userId })

        val partitioned = partitionGroupMembers(all)
        assertEquals(listOf("u1", "u2"), partitioned.competing.map { it.userId })
        assertEquals(listOf("u3", "u4"), partitioned.spectators.map { it.userId })
    }

    @Test
    fun roleChangePermissionsAndToggleTargetsAreStrict() {
        val admin = member("u1", "Omar", "admin")
        val coAdmin = member("u2", "Layla", "admin")
        val sibling = member("u3", "Zaid", "member")
        val mom = member("u4", "Mom", "spectator")

        assertTrue(canChangeMemberRole("admin", sibling, "u1"))
        assertTrue(canChangeMemberRole("admin", mom, "u1"))
        assertFalse(canChangeMemberRole("admin", admin, "u1"))
        assertFalse(canChangeMemberRole("admin", coAdmin, "u1"))

        assertFalse(canChangeMemberRole("member", sibling, "u3"))
        assertFalse(canChangeMemberRole("member", mom, "u3"))
        assertFalse(canChangeMemberRole("spectator", sibling, "u4"))

        assertEquals(GroupRole.SPECTATOR, nextToggleRole(sibling))
        assertEquals(GroupRole.MEMBER, nextToggleRole(mom))
        assertNull(nextToggleRole(admin))

        assertEquals("Admin", formatGroupRoleLabel("admin"))
        assertEquals("Admin (Competing)", formatGroupRoleLabel("admin", detailedAdmin = true))
        assertEquals("Member", formatGroupRoleLabel("member"))
        assertEquals("Spectator", formatGroupRoleLabel("spectator"))
    }

    @Test
    fun syncGroupsWithDetailUpdatesRoleAndCountsForLiveTransitions() {
        val initial = listOf(summary("g1", "member", memberCount = 2, spectatorCount = 0))
        val detailAfterDemotion = GroupDetail(
            id = "g1",
            name = "Family",
            timezone = "Asia/Amman",
            scoringConfig = sampleScoring,
            myRole = "spectator",
            members = listOf(
                member("u1", "Omar", "admin"),
                member("u2", "Zaid", "spectator")
            )
        )

        val synced = syncGroupsWithDetail(initial, detailAfterDemotion)
        assertEquals(1, synced.size)
        assertEquals("spectator", synced[0].role)
        assertEquals("Family", synced[0].name)
        assertEquals(1, synced[0].memberCount)
        assertEquals(1, synced[0].spectatorCount)
        assertTrue(isPureSpectator(synced, userLocation = null, hasOptedIntoTracking = false))
    }

    @Test
    fun parsesSpectatorDtosWithLegacyFallbacks() {
        assertEquals(GroupRole.ADMIN, GroupRole.fromApi("ADMIN"))
        assertEquals(GroupRole.SPECTATOR, GroupRole.fromApi("spectator"))
        assertEquals(GroupRole.MEMBER, GroupRole.fromApi("unknown"))
        assertNull(GroupRole.parseOrNull("owner"))

        val summaryWithSpectators = GroupSummary.fromJson(
            JSONObject()
                .put("id", "g1")
                .put("name", "Family")
                .put("role", "spectator")
                .put("member_count", 3)
                .put("spectator_count", 2)
                .put("timezone", "Asia/Amman")
        )
        assertTrue(summaryWithSpectators.isSpectator)
        assertFalse(summaryWithSpectators.isParticipant)
        assertEquals(3, summaryWithSpectators.memberCount)
        assertEquals(2, summaryWithSpectators.spectatorCount)

        val legacySummary = GroupSummary.fromJson(
            JSONObject()
                .put("id", "g2")
                .put("name", "Legacy")
                .put("role", "member")
                .put("member_count", 4)
                .put("timezone", "UTC")
        )
        assertEquals(0, legacySummary.spectatorCount)
        assertTrue(legacySummary.isParticipant)

        val spectatorInvite = InviteResponse.fromJson(
            JSONObject()
                .put("code", "SPEC1234")
                .put("role", "spectator")
                .put("web_link", "https://hudhud.znajjar.dev/join/SPEC1234")
                .put("app_link", "salawat://join?code=SPEC1234")
                .put("expires_at", JSONObject.NULL)
                .put("max_uses", 5)
        )
        assertEquals("spectator", spectatorInvite.role)
        assertTrue(spectatorInvite.isSpectator)
        assertEquals(5, spectatorInvite.maxUses)

        val legacyInvite = InviteResponse.fromJson(
            JSONObject()
                .put("code", "OLD12345")
                .put("web_link", "https://hudhud.znajjar.dev/join/OLD12345")
                .put("app_link", "salawat://join?code=OLD12345")
        )
        assertEquals("member", legacyInvite.role)
        assertFalse(legacyInvite.isSpectator)

        val preview = InvitePreview.fromJson(
            JSONObject()
                .put("code", "SPEC1234")
                .put("group_name", "Family")
                .put("role", "spectator")
                .put("valid", true)
                .put("reason", JSONObject.NULL)
        )
        assertTrue(preview.valid)
        assertTrue(preview.isSpectator)
        assertEquals("Family", preview.groupName)
        assertNull(preview.reason)

        val detail = GroupDetail.fromJson(
            JSONObject()
                .put("id", "g1")
                .put("name", "Family")
                .put("timezone", "Asia/Amman")
                .put("scoring_config", sampleScoring.toJson())
                .put("my_role", "spectator")
                .put(
                    "members",
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("user_id", "u1")
                                .put("display_name", "Omar")
                                .put("email", JSONObject.NULL)
                                .put("avatar_url", JSONObject.NULL)
                                .put("role", "admin")
                                .put("joined_at", "2026-12-01T08:00:00Z")
                                .put("timezone", "Asia/Amman")
                        )
                        .put(
                            JSONObject()
                                .put("user_id", "u2")
                                .put("display_name", "Mom")
                                .put("email", "mom@example.com")
                                .put("avatar_url", JSONObject.NULL)
                                .put("role", "spectator")
                                .put("joined_at", "2026-12-02T08:00:00Z")
                                .put("timezone", JSONObject.NULL)
                        )
                )
        )
        assertTrue(detail.isSpectator)
        assertFalse(detail.isAdmin)
        assertNull(detail.members[0].email)
        assertTrue(detail.members[1].isSpectator)
        assertEquals("mom@example.com", detail.members[1].email)
    }

    @Test
    fun resolveSpectatorAlertGroupGatesByRolePrefersServerEntryAndSynthesizesSafeFallback() {
        val adminMember = GroupMember(
            userId = "u1",
            displayName = "Omar",
            email = "omar@example.com",
            avatarUrl = "https://example.com/omar.png",
            role = "admin",
            joinedAt = "2026-12-01T08:00:00Z",
            timezone = "Asia/Amman"
        )
        val noLocMember = GroupMember(
            userId = "u2",
            displayName = "Zaid",
            email = null,
            avatarUrl = null,
            role = "member",
            joinedAt = "2026-12-02T08:00:00Z",
            timezone = null
        )
        val blankTzMember = GroupMember(
            userId = "u3",
            displayName = "Bilal",
            email = null,
            avatarUrl = null,
            role = "member",
            joinedAt = "2026-12-03T08:00:00Z",
            timezone = "   "
        )
        val spectatorMember = GroupMember(
            userId = "u4",
            displayName = "Mom",
            email = "mom@example.com",
            avatarUrl = null,
            role = "spectator",
            joinedAt = "2026-12-04T08:00:00Z",
            timezone = null
        )
        val members = listOf(adminMember, noLocMember, blankTzMember, spectatorMember)

        val serverConfig = SpectatorAlertGroup(
            groupId = "g1",
            groupName = "Family",
            groupTimezone = "Asia/Amman",
            enabled = true,
            minutesBeforeEnd = 25,
            participants = listOf(
                SpectatorAlertParticipant(
                    userId = "u1",
                    displayName = "Omar",
                    avatarUrl = "https://example.com/omar.png",
                    timezone = "Asia/Amman",
                    locationConfigured = true,
                    watched = false
                )
            ),
            ishaBedtimeEnabled = false,
            ishaBedtime = "23:00"
        )
        val otherGroupConfig = serverConfig.copy(groupId = "g-other", groupName = "Other")

        // Admins and competing members never get a spectator alert config
        val asAdmin = GroupDetail("g1", "Family", "Asia/Amman", sampleScoring, "admin", members)
        val asMember = GroupDetail("g1", "Family", "Asia/Amman", sampleScoring, "member", members)
        assertNull(resolveSpectatorAlertGroup(asAdmin, listOf(serverConfig)))
        assertNull(resolveSpectatorAlertGroup(asMember, listOf(serverConfig)))

        // Spectator prefers the server-backed config matching group.id
        val asSpectator = GroupDetail("g1", "Family", "Asia/Amman", sampleScoring, "spectator", members)
        val resolvedFromServer = resolveSpectatorAlertGroup(
            asSpectator,
            listOf(otherGroupConfig, serverConfig)
        )
        assertEquals(serverConfig, resolvedFromServer)

        // Spectator falls back to synthesized disabled default when server list doesn't include group yet
        val fallback = resolveSpectatorAlertGroup(asSpectator, listOf(otherGroupConfig))!!
        assertEquals("g1", fallback.groupId)
        assertEquals("Family", fallback.groupName)
        assertEquals("Asia/Amman", fallback.groupTimezone)
        assertFalse(fallback.enabled)
        assertEquals(DEFAULT_REMINDER_MINUTES, fallback.minutesBeforeEnd)
        assertEquals(DEFAULT_ISHA_BEDTIME_ENABLED, fallback.ishaBedtimeEnabled)
        assertEquals(DEFAULT_ISHA_BEDTIME, fallback.ishaBedtime)
        assertEquals(listOf("u1", "u2", "u3"), fallback.participants.map { it.userId })
        assertTrue(fallback.participants.all { it.watched })

        assertEquals("https://example.com/omar.png", fallback.participants[0].avatarUrl)
        assertEquals("Asia/Amman", fallback.participants[0].timezone)
        assertTrue(fallback.participants[0].locationConfigured)

        assertNull(fallback.participants[1].timezone)
        assertFalse(fallback.participants[1].locationConfigured)

        assertEquals("   ", fallback.participants[2].timezone)
        assertFalse(fallback.participants[2].locationConfigured)

        // Spectator in a group with zero competing members gets empty participant list
        val emptySpectatorGroup = GroupDetail(
            id = "g-empty",
            name = "Empty",
            timezone = "UTC",
            scoringConfig = sampleScoring,
            myRole = "spectator",
            members = listOf(spectatorMember)
        )
        val emptyFallback = resolveSpectatorAlertGroup(emptySpectatorGroup, emptyList())!!
        assertTrue(emptyFallback.participants.isEmpty())
        assertFalse(emptyFallback.enabled)
    }
}

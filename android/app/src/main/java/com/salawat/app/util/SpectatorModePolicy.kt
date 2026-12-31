package com.salawat.app.util

import com.salawat.app.data.GroupDetail
import com.salawat.app.data.GroupMember
import com.salawat.app.data.GroupRole
import com.salawat.app.data.GroupSummary
import com.salawat.app.data.SpectatorAlertGroup
import com.salawat.app.data.SpectatorAlertParticipant
import com.salawat.app.data.UserLocation
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME_ENABLED
import com.salawat.app.notifications.DEFAULT_REMINDER_MINUTES
import com.salawat.app.ui.MainTab

data class PartitionedGroupMembers(
    val competing: List<GroupMember>,
    val spectators: List<GroupMember>
)

/**
 * Pure spectator policy (matching Web PWA):
 * - True when the user belongs to at least one group, EVERY group has role `"spectator"`,
 *   they have NOT configured a personal prayer location, and they have NOT opted into
 *   personal prayer tracking on this device.
 * - 0-group solo users remain in full 3-tab mode so standalone prayer tracking works.
 * - Mixed-role users (participating in >= 1 group while spectating another) remain in full 3-tab mode.
 */
fun isPureSpectator(
    groups: List<GroupSummary>,
    userLocation: UserLocation?,
    hasOptedIntoTracking: Boolean = false
): Boolean {
    if (hasOptedIntoTracking) return false
    if (userLocation != null) return false
    if (groups.isEmpty()) return false
    return groups.all { it.isSpectator }
}

fun visibleMainTabs(isPureSpectator: Boolean): List<MainTab> =
    if (isPureSpectator) {
        listOf(MainTab.LEADERBOARD, MainTab.SETTINGS)
    } else {
        listOf(MainTab.TODAY, MainTab.LEADERBOARD, MainTab.SETTINGS)
    }

fun coerceActiveTab(requested: MainTab, isPureSpectator: Boolean): MainTab =
    if (isPureSpectator && requested == MainTab.TODAY) {
        MainTab.LEADERBOARD
    } else {
        requested
    }

fun shouldShowPersonalTrackingSettings(isPureSpectator: Boolean): Boolean =
    !isPureSpectator

fun filterCompetingMembers(members: List<GroupMember>): List<GroupMember> =
    members.filter { it.isParticipant }

fun partitionGroupMembers(members: List<GroupMember>): PartitionedGroupMembers {
    val competing = mutableListOf<GroupMember>()
    val spectators = mutableListOf<GroupMember>()
    for (member in members) {
        if (member.isSpectator) {
            spectators.add(member)
        } else {
            competing.add(member)
        }
    }
    return PartitionedGroupMembers(
        competing = competing,
        spectators = spectators
    )
}

/**
 * Returns true if an admin (`myRole == "admin"`) is allowed to toggle `targetMember`
 * between competing `"member"` and `"spectator"`.
 */
fun canChangeMemberRole(
    myRole: String?,
    targetMember: GroupMember,
    myUserId: String?
): Boolean {
    if (GroupRole.fromApi(myRole) != GroupRole.ADMIN) return false
    if (myUserId.isNullOrBlank() || targetMember.userId == myUserId) return false
    val targetRole = GroupRole.parseOrNull(targetMember.role) ?: return false
    return targetRole == GroupRole.MEMBER || targetRole == GroupRole.SPECTATOR
}

fun nextToggleRole(member: GroupMember): GroupRole? = when (GroupRole.parseOrNull(member.role)) {
    GroupRole.MEMBER -> GroupRole.SPECTATOR
    GroupRole.SPECTATOR -> GroupRole.MEMBER
    else -> null
}

fun formatGroupRoleLabel(role: String, detailedAdmin: Boolean = false): String =
    when (GroupRole.fromApi(role)) {
        GroupRole.ADMIN -> if (detailedAdmin) "Admin (Competing)" else "Admin"
        GroupRole.SPECTATOR -> "Spectator"
        GroupRole.MEMBER -> "Member"
    }

/**
 * Keeps the cached [GroupSummary] list synchronized with a freshly fetched [GroupDetail]
 * so live role promotions/demotions or roster updates immediately reflect in [isPureSpectator]
 * and the Group Switcher without waiting for a separate `listGroups()` round-trip.
 */
fun syncGroupsWithDetail(
    groups: List<GroupSummary>,
    detail: GroupDetail
): List<GroupSummary> {
    val competingCount = detail.members.count { it.isParticipant }
    val spectatorCount = detail.members.count { it.isSpectator }
    var matched = false
    val updated = groups.map { summary ->
        if (summary.id == detail.id) {
            matched = true
            summary.copy(
                name = detail.name,
                role = detail.myRole,
                memberCount = competingCount,
                spectatorCount = spectatorCount,
                timezone = detail.timezone
            )
        } else {
            summary
        }
    }
    return if (matched) updated else groups
}

/**
 * Resolves the [SpectatorAlertGroup] configuration for [group] in Group Settings.
 *
 * Returns `null` when [group] is not spectated (`!group.isSpectator`), so admins and
 * competing members never render spectator alert controls.
 *
 * When [group.isSpectator] is true, prefers the server-backed entry in [spectatorAlertGroups]
 * matching `group.id`; if absent (e.g. cold load or freshly changed role), synthesizes a safe
 * disabled default from [group] and its competing members.
 */
fun resolveSpectatorAlertGroup(
    group: GroupDetail,
    spectatorAlertGroups: List<SpectatorAlertGroup>,
    competingMembers: List<GroupMember> = filterCompetingMembers(group.members)
): SpectatorAlertGroup? {
    if (!group.isSpectator) return null
    spectatorAlertGroups.firstOrNull { it.groupId == group.id }?.let { return it }
    return SpectatorAlertGroup(
        groupId = group.id,
        groupName = group.name,
        groupTimezone = group.timezone,
        enabled = false,
        minutesBeforeEnd = DEFAULT_REMINDER_MINUTES,
        participants = competingMembers.map { member ->
            SpectatorAlertParticipant(
                userId = member.userId,
                displayName = member.displayName,
                avatarUrl = member.avatarUrl,
                timezone = member.timezone,
                locationConfigured = !member.timezone.isNullOrBlank(),
                watched = true
            )
        },
        ishaBedtimeEnabled = DEFAULT_ISHA_BEDTIME_ENABLED,
        ishaBedtime = DEFAULT_ISHA_BEDTIME
    )
}

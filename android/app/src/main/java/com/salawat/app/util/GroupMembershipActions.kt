package com.salawat.app.util

import com.salawat.app.data.GroupDetail
import com.salawat.app.data.GroupMember

data class LeaveGroupDialogCopy(
    val title: String,
    val body: String,
    val confirmLabel: String,
    val willDeleteGroup: Boolean,
    val nextAdminName: String?
)

fun canKickMember(
    group: GroupDetail,
    currentUserId: String?,
    member: GroupMember
): Boolean {
    if (!group.isAdmin) return false
    if (currentUserId.isNullOrBlank() || member.userId == currentUserId) return false
    return !member.isAdmin
}

fun canChangeMemberRole(
    group: GroupDetail,
    currentUserId: String?,
    member: GroupMember
): Boolean = canChangeMemberRole(
    myRole = group.myRole,
    targetMember = member,
    myUserId = currentUserId
)

/**
 * Mirrors backend admin handoff ordering (`AND role = 'member' ORDER BY joined_at ASC, user_id ASC LIMIT 1`).
 * Spectators are strictly excluded and are NEVER promoted to admin.
 */
fun findNextAdminCandidate(
    group: GroupDetail,
    currentUserId: String?
): GroupMember? {
    if (!group.isAdmin || currentUserId.isNullOrBlank()) return null
    val remainingCompeting = group.members.filter { it.userId != currentUserId && it.isParticipant }
    if (remainingCompeting.isEmpty()) return null
    if (remainingCompeting.any { it.isAdmin }) return null
    return remainingCompeting
        .sortedWith(compareBy<GroupMember> { it.joinedAt }.thenBy { it.userId })
        .firstOrNull()
}

fun buildLeaveGroupDialogCopy(
    group: GroupDetail,
    currentUserId: String?
): LeaveGroupDialogCopy {
    if (group.isSpectator) {
        return LeaveGroupDialogCopy(
            title = "Stop watching \"${group.name}\"?",
            body = "You will stop viewing \"${group.name}\" and its prayer progress. You'll need a new invite link to watch again.",
            confirmLabel = "Stop Watching",
            willDeleteGroup = false,
            nextAdminName = null
        )
    }

    val remainingOthers = group.members.filter { it.userId != currentUserId }
    val remainingCompeting = remainingOthers.filter { it.isParticipant }
    val remainingSpectators = remainingOthers.filter { it.isSpectator }

    if (remainingCompeting.isEmpty()) {
        val body = if (remainingSpectators.isNotEmpty()) {
            val specWord = if (remainingSpectators.size == 1) "spectator" else "spectators"
            "You are the only competing member in \"${group.name}\". Leaving will permanently delete this group, its history, and remove ${remainingSpectators.size} $specWord."
        } else {
            "You are the only member in \"${group.name}\". Leaving will permanently delete this group and its history."
        }
        return LeaveGroupDialogCopy(
            title = "Leave and delete \"${group.name}\"?",
            body = body,
            confirmLabel = "Leave & Delete",
            willDeleteGroup = true,
            nextAdminName = null
        )
    }

    val nextAdmin = findNextAdminCandidate(group, currentUserId)
    if (nextAdmin != null) {
        return LeaveGroupDialogCopy(
            title = "Leave \"${group.name}\"?",
            body = "You are the group admin. Leaving will transfer admin privileges to ${nextAdmin.displayName} and remove you from the leaderboard.",
            confirmLabel = "Leave Group",
            willDeleteGroup = false,
            nextAdminName = nextAdmin.displayName
        )
    }

    return LeaveGroupDialogCopy(
        title = "Leave \"${group.name}\"?",
        body = "You will be removed from \"${group.name}\" and its leaderboard. You'll need a new invite link to rejoin.",
        confirmLabel = "Leave Group",
        willDeleteGroup = false,
        nextAdminName = null
    )
}

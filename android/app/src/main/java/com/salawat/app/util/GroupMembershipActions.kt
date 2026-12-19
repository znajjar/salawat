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
    return member.role != "admin"
}

/**
 * Mirrors backend admin handoff ordering (`ORDER BY joined_at ASC, user_id ASC LIMIT 1`).
 */
fun findNextAdminCandidate(
    group: GroupDetail,
    currentUserId: String?
): GroupMember? {
    if (!group.isAdmin || currentUserId.isNullOrBlank()) return null
    val remaining = group.members.filter { it.userId != currentUserId }
    if (remaining.isEmpty()) return null
    if (remaining.any { it.role == "admin" }) return null
    return remaining.sortedWith(compareBy<GroupMember> { it.joinedAt }.thenBy { it.userId }).firstOrNull()
}

fun buildLeaveGroupDialogCopy(
    group: GroupDetail,
    currentUserId: String?
): LeaveGroupDialogCopy {
    val remainingCount = group.members.count { it.userId != currentUserId }
    if (remainingCount == 0) {
        return LeaveGroupDialogCopy(
            title = "Leave and delete \"${group.name}\"?",
            body = "You are the only member in \"${group.name}\". Leaving will permanently delete this group and its history.",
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

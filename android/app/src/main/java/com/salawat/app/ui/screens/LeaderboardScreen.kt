package com.salawat.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.salawat.app.R
import com.salawat.app.data.GroupSummary
import com.salawat.app.data.LeaderboardEntry
import com.salawat.app.data.PrayerName
import com.salawat.app.data.formatMultiplierPct
import com.salawat.app.data.formatZoneSummary
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.StreakFlameIcon
import com.salawat.app.ui.components.StreakInlineBadge
import com.salawat.app.ui.components.TimezonePickerSheet
import com.salawat.app.ui.components.UserAvatar
import java.text.NumberFormat
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

@Composable
fun LeaderboardScreen(
    state: SalawatUiState,
    onChangeMonth: (Long) -> Unit,
    onRefresh: () -> Unit,
    onOpenGroup: (String) -> Unit,
    onCreateGroup: (name: String, timezone: String?) -> Unit,
    onJoinInvite: (String) -> Unit,
    onOpenPrayerLog: () -> Unit,
    onOpenGroupSettings: () -> Unit
) {
    var showGroupSwitcher by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    val defaultTimezone = state.userLocation?.timezone ?: ZoneId.systemDefault().id

    if (state.groups.isEmpty() && state.activeGroup == null) {
        EmptyGroupsLeaderboardContent(
            state = state,
            onJoinInvite = onJoinInvite,
            onOpenCreateGroup = { showCreateDialog = true },
            onRefresh = onRefresh
        )
    } else {
        ActiveGroupLeaderboardContent(
            state = state,
            onChangeMonth = onChangeMonth,
            onRefresh = onRefresh,
            onOpenSwitcher = { showGroupSwitcher = true },
            onOpenPrayerLog = onOpenPrayerLog,
            onOpenGroupSettings = onOpenGroupSettings
        )
    }

    if (showGroupSwitcher) {
        GroupSwitcherSheet(
            groups = state.groups,
            activeGroupId = state.activeGroup?.id,
            pendingInviteCode = state.pendingInviteCode,
            isLoading = state.isLoading,
            onDismiss = { showGroupSwitcher = false },
            onSelectGroup = { groupId ->
                showGroupSwitcher = false
                onOpenGroup(groupId)
            },
            onJoinInvite = { raw ->
                showGroupSwitcher = false
                onJoinInvite(raw)
            },
            onOpenCreateGroup = {
                showGroupSwitcher = false
                showCreateDialog = true
            }
        )
    }

    if (showCreateDialog) {
        CreateGroupDialog(
            defaultTimezone = defaultTimezone,
            onDismiss = { showCreateDialog = false },
            onCreate = { name, tz ->
                showCreateDialog = false
                onCreateGroup(name, tz)
            }
        )
    }
}

@Composable
private fun EmptyGroupsLeaderboardContent(
    state: SalawatUiState,
    onJoinInvite: (String) -> Unit,
    onOpenCreateGroup: () -> Unit,
    onRefresh: () -> Unit
) {
    var inviteInput by remember(state.pendingInviteCode) {
        mutableStateOf(state.pendingInviteCode.orEmpty())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Leaderboard",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh groups")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Compete with Family & Friends",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "You're not in any groups yet. Your prayers logged on Today automatically count toward every group you join.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Join a Group", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = inviteInput,
                    onValueChange = { inviteInput = it },
                    label = { Text("Invite Link or Code") },
                    placeholder = { Text("Paste salawat://..., https://.../join/..., or CODE") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onJoinInvite(inviteInput) },
                    enabled = inviteInput.isNotBlank() && !state.isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Join Group")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Start a New Group", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Create a group to customize scoring rules and invite siblings or friends.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = onOpenCreateGroup,
                    enabled = !state.isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Create New Group")
                }
            }
        }
    }
}

@Composable
private fun ActiveGroupLeaderboardContent(
    state: SalawatUiState,
    onChangeMonth: (Long) -> Unit,
    onRefresh: () -> Unit,
    onOpenSwitcher: () -> Unit,
    onOpenPrayerLog: () -> Unit,
    onOpenGroupSettings: () -> Unit
) {
    val group = state.activeGroup
    val lb = state.leaderboard
    val myId = state.currentUser?.id
    val displayGroupName = group?.name ?: state.groups.firstOrNull()?.name ?: "Leaderboard"
    val effectiveTimezone = lb?.timezone ?: group?.timezone ?: state.userLocation?.timezone ?: ZoneId.systemDefault().id
    val zoneId = remember(effectiveTimezone) {
        try {
            ZoneId.of(effectiveTimezone)
        } catch (_: Exception) {
            ZoneId.systemDefault()
        }
    }
    val currentMonth = remember(zoneId) { YearMonth.now(zoneId) }
    val isCurrentMonth = state.selectedMonth == currentMonth

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(
                                onClickLabel = "Switch group",
                                onClick = onOpenSwitcher
                            )
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = displayGroupName,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_switch_group),
                            contentDescription = "Switch group",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onOpenPrayerLog,
                        enabled = group != null
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_prayer_log),
                            contentDescription = "Prayer Log"
                        )
                    }
                    IconButton(
                        onClick = onOpenGroupSettings,
                        enabled = group != null
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_group_settings),
                            contentDescription = "Group settings"
                        )
                    }
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh leaderboard")
                    }
                }
            }

            if (lb == null) {
                Text(
                    text = "Loading leaderboard...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val winner = lb.entries.firstOrNull { it.userId == lb.winnerUserId }
                if (winner != null) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            UserAvatar(
                                displayName = winner.displayName,
                                avatarUrl = winner.avatarUrl,
                                size = 52.dp,
                                borderColor = MaterialTheme.colorScheme.secondary
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = if (lb.isMonthComplete) "Month Winner" else "Current Leader",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = "${winner.displayName} — ${formatPoints(winner.totalPoints)} pts",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (winner.activeStreak > 0) {
                                        StreakFlameIcon(
                                            color = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "${winner.activeStreak}d streak · ${formatMultiplierPct(winner.weeklyMultiplierPct)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
                                        )
                                    } else {
                                        Text(
                                            text = formatMultiplierPct(winner.weeklyMultiplierPct),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (lb.entries.isEmpty()) {
                    Text("No members in this group yet.")
                } else {
                    lb.entries.forEach { entry ->
                        LeaderboardRow(entry = entry, isMe = entry.userId == myId)
                    }
                }
            }

            Spacer(modifier = Modifier.height(84.dp))
        }

        FloatingMonthSelector(
            selectedMonth = state.selectedMonth,
            isCurrentMonth = isCurrentMonth,
            isMonthComplete = lb?.isMonthComplete == true,
            timezone = lb?.timezone ?: group?.timezone,
            onPreviousMonth = { onChangeMonth(-1) },
            onNextMonth = { onChangeMonth(1) },
            onJumpToThisMonth = {
                val delta = ChronoUnit.MONTHS.between(state.selectedMonth, currentMonth)
                if (delta != 0L) onChangeMonth(delta)
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }
}

@Composable
internal fun FloatingMonthSelector(
    selectedMonth: YearMonth,
    isCurrentMonth: Boolean,
    isMonthComplete: Boolean,
    timezone: String?,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onJumpToThisMonth: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onPreviousMonth) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Previous month",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .then(
                        if (!isCurrentMonth) {
                            Modifier.clickable(
                                onClickLabel = "Jump to this month",
                                onClick = onJumpToThisMonth
                            )
                        } else {
                            Modifier
                        }
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = selectedMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy")),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isMonthComplete || !timezone.isNullOrBlank() || !isCurrentMonth) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isMonthComplete) {
                            Text(
                                text = "Final",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1
                            )
                        }
                        if (!timezone.isNullOrBlank()) {
                            Text(
                                text = if (isMonthComplete) "\u00B7 $timezone" else timezone,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                        if (!isCurrentMonth) {
                            Text(
                                text = if (isMonthComplete || !timezone.isNullOrBlank()) {
                                    "\u00B7 This Month"
                                } else {
                                    "This Month"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            IconButton(onClick = onNextMonth) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Next month",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupSwitcherSheet(
    groups: List<GroupSummary>,
    activeGroupId: String?,
    pendingInviteCode: String?,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onSelectGroup: (String) -> Unit,
    onJoinInvite: (String) -> Unit,
    onOpenCreateGroup: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var inviteInput by remember(pendingInviteCode) { mutableStateOf(pendingInviteCode.orEmpty()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Switch Group",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(items = groups, key = { it.id }) { group ->
                    val isSelected = group.id == activeGroupId
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectGroup(group.id) },
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = group.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${group.memberCount} members • ${group.timezone}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (group.role == "admin") "Admin" else "Member",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Active group",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            Text(
                text = "Join Another Group",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inviteInput,
                    onValueChange = { inviteInput = it },
                    placeholder = { Text("Invite link or code") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { onJoinInvite(inviteInput) },
                    enabled = inviteInput.isNotBlank() && !isLoading
                ) {
                    Text("Join")
                }
            }

            FilledTonalButton(
                onClick = onOpenCreateGroup,
                enabled = !isLoading,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create New Group")
            }
        }
    }
}

@Composable
fun CreateGroupDialog(
    defaultTimezone: String,
    onDismiss: () -> Unit,
    onCreate: (name: String, timezone: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var tzText by remember(defaultTimezone) { mutableStateOf(defaultTimezone) }
    var showTimezoneSheet by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start New Group") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Group Name") },
                    placeholder = { Text("Family Salawat") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Group Timezone (IANA)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showTimezoneSheet = true },
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = formatZoneSummary(tzText),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Choose timezone",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = "Used for monthly leaderboard cutoff dates. Each member uses their own personal prayer location.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank() && tzText.isNotBlank()) {
                        onCreate(name.trim(), tzText.trim())
                    }
                },
                enabled = name.isNotBlank() && tzText.isNotBlank()
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )

    if (showTimezoneSheet) {
        TimezonePickerSheet(
            currentZoneId = tzText,
            onDismiss = { showTimezoneSheet = false },
            onSelectZone = { picked ->
                tzText = picked
                showTimezoneSheet = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LeaderboardRow(entry: LeaderboardEntry, isMe: Boolean) {
    val isMultiplierBoosted = entry.weeklyMultiplierPct > 100
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isMe) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            },
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            text = "#${entry.rank}",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    UserAvatar(
                        displayName = entry.displayName,
                        avatarUrl = entry.avatarUrl,
                        size = 40.dp,
                        borderColor = if (isMe) MaterialTheme.colorScheme.primary else null
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = entry.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            StreakInlineBadge(
                                activeStreak = entry.activeStreak,
                                streakStatus = entry.streakStatus
                            )
                        }
                        Text(
                            text = "${entry.prayersLogged} logged • ${entry.onTimeCount} on-time • ${entry.lateCount} late",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "${formatPoints(entry.totalPoints)} pts",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false
                    )
                    Surface(
                        color = if (isMultiplierBoosted) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = formatMultiplierPct(entry.weeklyMultiplierPct),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isMultiplierBoosted) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                PrayerName.entries.forEach { p ->
                    val pts = entry.perPrayerPoints[p] ?: 0
                    AssistChip(
                        onClick = {},
                        label = { Text("${p.label}: ${formatPoints(pts)}") }
                    )
                }
                if (entry.dayCompletionBonusPoints > 0) {
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                text = "Bonus: +${formatPoints(entry.dayCompletionBonusPoints)}",
                                fontWeight = FontWeight.SemiBold
                            )
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            labelColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ),
                        border = AssistChipDefaults.assistChipBorder(
                            enabled = true,
                            borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                        )
                    )
                }
            }
        }
    }
}

private fun formatPoints(points: Int): String =
    NumberFormat.getIntegerInstance(Locale.US).format(points)

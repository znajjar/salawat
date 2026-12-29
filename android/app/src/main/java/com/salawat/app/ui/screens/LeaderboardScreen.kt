package com.salawat.app.ui.screens

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.salawat.app.R
import com.salawat.app.data.GroupPrayerLogItem
import com.salawat.app.data.GroupSummary
import com.salawat.app.data.LeaderboardEntry
import com.salawat.app.data.PrayerName
import com.salawat.app.data.TimingStatus
import com.salawat.app.data.TodayPrayerSlot
import com.salawat.app.data.formatMultiplierPct
import com.salawat.app.data.formatZoneSummary
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.PrayerLogDetailSheet
import com.salawat.app.ui.components.StreakInlineBadge
import com.salawat.app.ui.components.TimezonePickerSheet
import com.salawat.app.ui.components.UserAvatar
import com.salawat.app.ui.theme.LocalSalawatExtendedColors
import com.salawat.app.util.LeaderboardStripMode
import com.salawat.app.util.MatrixTileVisualState
import com.salawat.app.util.canStepLeaderboardNextDay
import com.salawat.app.util.canStepLeaderboardNextMonth
import com.salawat.app.util.computeLeaderMargin
import com.salawat.app.util.computeOnTimePercentage
import com.salawat.app.util.computeTodayMatrixProgress
import com.salawat.app.util.formatCompletedMonthPointsHeader
import com.salawat.app.util.formatGroupRoleLabel
import com.salawat.app.util.formatLeaderboardBarDate
import com.salawat.app.util.formatLeaderboardEyebrowDate
import com.salawat.app.util.formatLeaderboardFinalDateLabel
import com.salawat.app.util.formatLeaderboardMonthRange
import com.salawat.app.util.formatLeaderboardPoints
import com.salawat.app.util.formatLeaderMarginLabel
import com.salawat.app.util.formatMatrixPrayerLabel
import com.salawat.app.util.formatMatrixTileStatusLine
import com.salawat.app.util.formatMatrixTileTimeLine
import com.salawat.app.util.formatShortTimezoneLabel
import com.salawat.app.util.formatTodayContextChip
import com.salawat.app.util.hasTodayPrayerSlots
import com.salawat.app.util.isDifferentTimezone
import com.salawat.app.util.isGoldLeaderEntry
import com.salawat.app.util.parseIsoLocalDateOrNull
import com.salawat.app.util.resolveLeaderboardStripMode
import com.salawat.app.util.resolveMatrixTileState
import com.salawat.app.util.safeZoneIdOrDefault
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

@Composable
fun LeaderboardScreen(
    state: SalawatUiState,
    use24Hour: Boolean,
    viewerTimezone: String,
    onChangeDay: (Long) -> Unit,
    onChangeMonth: (Long) -> Unit,
    onJumpToLatest: () -> Unit,
    onRefresh: () -> Unit,
    onOpenGroup: (String) -> Unit,
    onCreateGroup: (name: String, timezone: String?) -> Unit,
    onJoinInvite: (String) -> Unit,
    onOpenPrayerLog: () -> Unit,
    onOpenGroupSettings: () -> Unit
) {
    var showGroupSwitcher by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    val defaultTimezone = state.userLocation?.timezone ?: viewerTimezone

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
            use24Hour = use24Hour,
            viewerTimezone = viewerTimezone,
            onChangeDay = onChangeDay,
            onChangeMonth = onChangeMonth,
            onJumpToLatest = onJumpToLatest,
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
            isPureSpectator = state.isPureSpectator,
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
    use24Hour: Boolean,
    viewerTimezone: String,
    onChangeDay: (Long) -> Unit,
    onChangeMonth: (Long) -> Unit,
    onJumpToLatest: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSwitcher: () -> Unit,
    onOpenPrayerLog: () -> Unit,
    onOpenGroupSettings: () -> Unit
) {
    val group = state.activeGroup
    val lb = state.leaderboard
    val myId = state.currentUser?.id
    val extended = LocalSalawatExtendedColors.current
    val activeGroupSummary = remember(group?.id, state.groups) {
        group?.let { g -> state.groups.firstOrNull { it.id == g.id } } ?: state.groups.firstOrNull()
    }
    val isSpectatingActiveGroup = group?.isSpectator ?: (activeGroupSummary?.isSpectator == true)
    val isMixedRoleSpectator = isSpectatingActiveGroup && !state.isPureSpectator
    val spectatorCount = remember(group, activeGroupSummary) {
        group?.members?.count { it.isSpectator } ?: (activeGroupSummary?.spectatorCount ?: 0)
    }
    val displayGroupName = group?.name ?: state.groups.firstOrNull()?.name ?: "Leaderboard"
    val effectiveGroupTimezone = lb?.timezone ?: group?.timezone ?: viewerTimezone
    val groupZoneId = remember(effectiveGroupTimezone) {
        safeZoneIdOrDefault(effectiveGroupTimezone)
    }
    val effectiveViewerTimezone = state.userLocation?.timezone ?: viewerTimezone
    val viewerZoneId = remember(effectiveViewerTimezone) {
        safeZoneIdOrDefault(effectiveViewerTimezone)
    }

    var selectedLog by remember { mutableStateOf<GroupPrayerLogItem?>(null) }
    var now by remember { mutableStateOf(Instant.now()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            now = Instant.now()
        }
    }

    LaunchedEffect(group?.id, state.selectedLeaderboardDate) {
        selectedLog = null
    }

    val groupTodayDate = remember(now, groupZoneId) {
        now.atZone(groupZoneId).toLocalDate()
    }
    val viewerTodayDate = remember(now, viewerZoneId) {
        now.atZone(viewerZoneId).toLocalDate()
    }
    val effectiveSelectedDate = remember(state.selectedLeaderboardDate, groupTodayDate) {
        if (state.selectedLeaderboardDate.isAfter(groupTodayDate)) {
            groupTodayDate
        } else {
            state.selectedLeaderboardDate
        }
    }
    val effectiveAsOfDate = remember(lb?.asOfDate, effectiveSelectedDate) {
        parseIsoLocalDateOrNull(lb?.asOfDate) ?: effectiveSelectedDate
    }
    val currentMonth = remember(groupTodayDate) { YearMonth.from(groupTodayDate) }
    val isCurrentMonth = YearMonth.from(effectiveSelectedDate) == currentMonth
    val isMonthComplete = lb?.isMonthComplete == true
    val isHistoricalSnapshot = !isMonthComplete && (
        lb?.isHistoricalSnapshot == true || effectiveAsOfDate.isBefore(groupTodayDate)
    )
    val canNextDay = canStepLeaderboardNextDay(effectiveSelectedDate, groupTodayDate)
    val canNextMonth = canStepLeaderboardNextMonth(effectiveSelectedDate, groupTodayDate)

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
                    if (isSpectatingActiveGroup) {
                        FilledTonalButton(
                            onClick = onOpenPrayerLog,
                            enabled = group != null,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_prayer_log),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Prayer Log",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    } else {
                        IconButton(
                            onClick = onOpenPrayerLog,
                            enabled = group != null
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_prayer_log),
                                contentDescription = "Prayer Log"
                            )
                        }
                    }
                    IconButton(
                        onClick = onOpenGroupSettings,
                        enabled = group != null
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_group_settings),
                            contentDescription = if (isSpectatingActiveGroup) "Group info" else "Group settings"
                        )
                    }
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh leaderboard")
                    }
                }
            }

            if (isSpectatingActiveGroup) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = extended.spectatorBg,
                        border = BorderStroke(1.dp, extended.spectatorBorder),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_spectator),
                                contentDescription = null,
                                tint = extended.spectatorFg,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Viewing as Spectator",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = extended.spectatorFg,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    if (isMixedRoleSpectator) {
                        Text(
                            text = "Your prayers aren't counted here",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            if (lb == null) {
                Text(
                    text = "Loading leaderboard...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (lb.entries.isEmpty()) {
                Text(
                    text = if (spectatorCount > 0 || isSpectatingActiveGroup) {
                        "No competing members in this group yet."
                    } else {
                        "No members in this group yet."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LeaderboardOverviewStrip(
                    entries = lb.entries,
                    asOfDate = effectiveAsOfDate,
                    isMonthComplete = isMonthComplete,
                    isHistoricalSnapshot = isHistoricalSnapshot
                )
                val anyEntryHasToday = remember(lb.entries) {
                    lb.entries.any { it.todayPrayerDate != null }
                }
                val showSlotLegend = remember(lb.entries) {
                    hasTodayPrayerSlots(lb.entries)
                }
                val isViewingActiveMonth = !isMonthComplete && (anyEntryHasToday || isCurrentMonth || isHistoricalSnapshot)
                if (isViewingActiveMonth) {
                    PrayerMatrixLegendStrip(
                        hasLiveSlots = showSlotLegend,
                        isHistoricalSnapshot = isHistoricalSnapshot
                    )
                }
                val completedMonthHeader = remember(lb.month, state.selectedMonth) {
                    formatCompletedMonthPointsHeader(lb.month, state.selectedMonth)
                }
                lb.entries.forEach { entry ->
                    val isGoldLeader = isGoldLeaderEntry(lb.winnerUserId, entry.userId)
                    val leadMargin = if (isGoldLeader) {
                        computeLeaderMargin(lb.entries, entry)
                    } else {
                        null
                    }
                    val stripMode = resolveLeaderboardStripMode(
                        entry = entry,
                        isMonthComplete = isMonthComplete,
                        anyEntryHasToday = anyEntryHasToday,
                        isCurrentMonth = isCurrentMonth || isHistoricalSnapshot
                    )
                    LeaderboardMemberCard(
                        entry = entry,
                        isGoldLeader = isGoldLeader,
                        isMonthComplete = isMonthComplete,
                        isHistoricalSnapshot = isHistoricalSnapshot,
                        snapshotDate = effectiveAsOfDate,
                        groupTodayDate = groupTodayDate,
                        leadMargin = leadMargin,
                        stripMode = stripMode,
                        completedMonthHeader = completedMonthHeader,
                        viewerTimezone = effectiveViewerTimezone,
                        viewerTodayDate = viewerTodayDate,
                        fallbackZoneId = groupZoneId,
                        use24Hour = use24Hour,
                        onSelectLog = { logItem -> selectedLog = logItem }
                    )
                }
            }

            Spacer(modifier = Modifier.height(84.dp))
        }

        FloatingLeaderboardDateBar(
            selectedDate = effectiveSelectedDate,
            todayDate = groupTodayDate,
            isMonthComplete = isMonthComplete,
            canNextDay = canNextDay,
            canNextMonth = canNextMonth,
            onPreviousMonth = { onChangeMonth(-1) },
            onPreviousDay = { onChangeDay(-1) },
            onNextDay = { onChangeDay(1) },
            onNextMonth = { onChangeMonth(1) },
            onJumpToLatest = onJumpToLatest,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }

    selectedLog?.let { item ->
        PrayerLogDetailSheet(
            item = item,
            isMe = item.userId == myId,
            scoringRule = group?.scoringConfig?.ruleFor(item.prayer),
            viewerTimezone = effectiveViewerTimezone,
            viewerZoneId = viewerZoneId,
            fallbackZoneId = groupZoneId,
            use24Hour = use24Hour,
            now = now,
            onDismiss = { selectedLog = null }
        )
    }
}

@Composable
private fun LeaderboardOverviewStrip(
    entries: List<LeaderboardEntry>,
    asOfDate: LocalDate,
    isMonthComplete: Boolean,
    isHistoricalSnapshot: Boolean
) {
    val extended = LocalSalawatExtendedColors.current
    val totalPrayers = remember(entries) { entries.sumOf { it.prayersLogged } }
    val totalOnTime = remember(entries) { entries.sumOf { it.onTimeCount } }
    val onTimePct = remember(totalOnTime, totalPrayers) {
        computeOnTimePercentage(totalOnTime, totalPrayers)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${formatLeaderboardPoints(totalPrayers)} prayers \u00B7 $onTimePct% on-time",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_group_settings),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = entries.size.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                when {
                    isMonthComplete -> {
                        Surface(
                            color = extended.goldEyebrowBg,
                            border = BorderStroke(1.dp, extended.goldEyebrowBorder),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_trophy),
                                    contentDescription = null,
                                    tint = extended.goldEyebrowInk,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = formatLeaderboardFinalDateLabel(asOfDate),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = extended.goldEyebrowInk,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    isHistoricalSnapshot -> {
                        Text(
                            text = formatLeaderboardMonthRange(asOfDate),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    else -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                            Text(
                                text = "Live",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingLeaderboardDateBar(
    selectedDate: LocalDate,
    todayDate: LocalDate,
    isMonthComplete: Boolean,
    canNextDay: Boolean,
    canNextMonth: Boolean,
    onPreviousMonth: () -> Unit,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit,
    onNextMonth: () -> Unit,
    onJumpToLatest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isViewingToday = !canNextDay && !isMonthComplete
    val dateLabel = remember(selectedDate, todayDate) {
        formatLeaderboardBarDate(selectedDate, todayDate)
    }
    val disabledBg = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f)
    val disabledBorder = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val disabledFg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
    val monthEnabledBg = MaterialTheme.colorScheme.surfaceContainer
    val monthEnabledBorder = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    val monthEnabledFg = MaterialTheme.colorScheme.onSurface
    val dayEnabledBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.68f)
    val dayEnabledBorder = MaterialTheme.colorScheme.primary.copy(alpha = 0.26f)
    val dayEnabledFg = MaterialTheme.colorScheme.primary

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
                .padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Outer Left: Previous month («)
            DateBarChevronButton(
                iconRes = R.drawable.ic_chevrons_left,
                contentDescription = "Previous month",
                enabled = true,
                width = 34.dp,
                bgColor = monthEnabledBg,
                borderColor = monthEnabledBorder,
                iconTint = monthEnabledFg,
                onClick = onPreviousMonth
            )

            // Inner Left: Previous day (‹)
            DateBarChevronButton(
                iconRes = R.drawable.ic_chevron_left,
                contentDescription = "Previous day",
                enabled = true,
                width = 38.dp,
                bgColor = dayEnabledBg,
                borderColor = dayEnabledBorder,
                iconTint = dayEnabledFg,
                onClick = onPreviousDay
            )

            // Center: Date + live/latest/final status row
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                if (isViewingToday) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Text(
                            text = "Today \u00B7 Live",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isMonthComplete) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = "Final",
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        Surface(
                            onClick = onJumpToLatest,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_rotate_ccw),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "Latest",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // Inner Right: Next day (›)
            DateBarChevronButton(
                iconRes = R.drawable.ic_chevron_right,
                contentDescription = "Next day",
                enabled = canNextDay,
                width = 38.dp,
                bgColor = if (canNextDay) dayEnabledBg else disabledBg,
                borderColor = if (canNextDay) dayEnabledBorder else disabledBorder,
                iconTint = if (canNextDay) dayEnabledFg else disabledFg,
                onClick = onNextDay
            )

            // Outer Right: Next month (»)
            DateBarChevronButton(
                iconRes = R.drawable.ic_chevrons_right,
                contentDescription = "Next month",
                enabled = canNextMonth,
                width = 34.dp,
                bgColor = if (canNextMonth) monthEnabledBg else disabledBg,
                borderColor = if (canNextMonth) monthEnabledBorder else disabledBorder,
                iconTint = if (canNextMonth) monthEnabledFg else disabledFg,
                onClick = onNextMonth
            )
        }
    }
}

@Composable
private fun DateBarChevronButton(
    iconRes: Int,
    contentDescription: String,
    enabled: Boolean,
    width: Dp,
    bgColor: Color,
    borderColor: Color,
    iconTint: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .width(width)
            .height(42.dp),
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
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

            IconButton(
                onClick = onNextMonth,
                enabled = !isCurrentMonth
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Next month",
                    tint = if (!isCurrentMonth) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                    }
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
    isPureSpectator: Boolean,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onSelectGroup: (String) -> Unit,
    onJoinInvite: (String) -> Unit,
    onOpenCreateGroup: () -> Unit
) {
    val extended = LocalSalawatExtendedColors.current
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
                                val memberWord = if (group.memberCount == 1) "member" else "members"
                                val spectatorSuffix = if (group.spectatorCount > 0) {
                                    val specWord = if (group.spectatorCount == 1) "spectator" else "spectators"
                                    " \u00B7 ${group.spectatorCount} $specWord"
                                } else {
                                    ""
                                }
                                Text(
                                    text = "${group.memberCount} $memberWord$spectatorSuffix \u2022 ${group.timezone}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (group.isSpectator) {
                                    Surface(
                                        color = extended.spectatorBg,
                                        border = BorderStroke(1.dp, extended.spectatorBorder),
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_spectator),
                                                contentDescription = null,
                                                tint = extended.spectatorFg,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Text(
                                                text = "Spectator",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = extended.spectatorFg
                                            )
                                        }
                                    }
                                } else {
                                    Text(
                                        text = formatGroupRoleLabel(group.role),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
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

            if (isPureSpectator) {
                TextButton(
                    onClick = onOpenCreateGroup,
                    enabled = !isLoading,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Start a competing group")
                }
            } else {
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

@Composable
private fun LeaderboardMemberCard(
    entry: LeaderboardEntry,
    isGoldLeader: Boolean,
    isMonthComplete: Boolean,
    isHistoricalSnapshot: Boolean,
    snapshotDate: LocalDate,
    groupTodayDate: LocalDate,
    leadMargin: Int?,
    stripMode: LeaderboardStripMode,
    completedMonthHeader: String,
    viewerTimezone: String,
    viewerTodayDate: LocalDate,
    fallbackZoneId: ZoneId,
    use24Hour: Boolean,
    onSelectLog: (GroupPrayerLogItem) -> Unit
) {
    val extended = LocalSalawatExtendedColors.current
    val cardShape = RoundedCornerShape(12.dp)
    val isMultiplierBoosted = entry.weeklyMultiplierPct > 100
    val abbreviatePrayers = LocalDensity.current.fontScale > 1.15f

    var cardCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var avatarCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var avatarCenterInCard by remember { mutableStateOf<Offset?>(null) }

    fun updateAvatarCenter(root: LayoutCoordinates?, avatar: LayoutCoordinates?) {
        if (root == null || !root.isAttached || avatar == null || !avatar.isAttached) return
        val topLeft = root.localPositionOf(avatar, Offset.Zero)
        val next = Offset(
            x = topLeft.x + avatar.size.width / 2f,
            y = topLeft.y + avatar.size.height / 2f
        )
        val prev = avatarCenterInCard
        if (prev == null || abs(prev.x - next.x) > 0.5f || abs(prev.y - next.y) > 0.5f) {
            avatarCenterInCard = next
        }
    }

    val shineModifier = if (isGoldLeader) {
        rememberLeaderSatinShineModifier(
            avatarCenterInCard = avatarCenterInCard,
            isDark = extended.isDark
        )
    } else {
        Modifier
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isGoldLeader) {
                extended.goldCardSurface
            } else {
                MaterialTheme.colorScheme.surface
            },
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        border = BorderStroke(
            width = if (isGoldLeader) 1.25.dp else 1.dp,
            color = if (isGoldLeader) {
                extended.goldCardBorder
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            }
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .then(
                    if (isGoldLeader) {
                        Modifier.onGloballyPositioned { coords ->
                            cardCoords = coords
                            updateAvatarCenter(coords, avatarCoords)
                        }
                    } else {
                        Modifier
                    }
                )
                .then(shineModifier)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isGoldLeader) {
                    LeaderCardEyebrow(
                        isMonthComplete = isMonthComplete,
                        isHistoricalSnapshot = isHistoricalSnapshot,
                        snapshotDate = snapshotDate,
                        leadMargin = leadMargin
                    )
                }

                // Top monthly standing row (no You pill, no You highlight, single-line name row)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        RankBadge(
                            rank = entry.rank,
                            isGoldLeader = isGoldLeader,
                            isMonthComplete = isMonthComplete
                        )
                        UserAvatar(
                            displayName = entry.displayName,
                            avatarUrl = entry.avatarUrl,
                            size = 40.dp,
                            borderColor = if (isGoldLeader) MaterialTheme.colorScheme.secondary else null,
                            borderWidth = if (isGoldLeader) 2.25.dp else 1.5.dp,
                            modifier = if (isGoldLeader) {
                                Modifier.onGloballyPositioned { coords ->
                                    avatarCoords = coords
                                    updateAvatarCenter(cardCoords, coords)
                                }
                            } else {
                                Modifier
                            }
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
                                    streakStatus = entry.streakStatus,
                                    isGoldLeader = isGoldLeader
                                )
                            }
                            Text(
                                text = "${entry.prayersLogged} logged \u00B7 ${entry.onTimeCount} on-time \u00B7 ${entry.lateCount} late",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isGoldLeader) {
                                    extended.goldMutedInk
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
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
                            text = "${formatLeaderboardPoints(entry.totalPoints)} pts",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFeatureSettings = "tnum"
                            ),
                            fontWeight = FontWeight.Bold,
                            color = if (isGoldLeader) {
                                extended.goldPointsInk
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            maxLines = 1,
                            softWrap = false
                        )
                        MultiplierBadge(
                            multiplierPct = entry.weeklyMultiplierPct,
                            isBoosted = isMultiplierBoosted,
                            isGoldLeader = isGoldLeader
                        )
                    }
                }

                // Monthly 5/5 completion bonus stays in the monthly section ABOVE the hairline divider
                if (entry.dayCompletionBonusPoints > 0) {
                    val bonusLabel = formatLeaderboardPoints(entry.dayCompletionBonusPoints)
                    val bonusA11y = "${entry.completedDaysCount} completed 5/5 days (+$bonusLabel pts)"
                    Surface(
                        modifier = Modifier.semantics { contentDescription = bonusA11y },
                        color = if (isGoldLeader) {
                            extended.goldStreakActiveBg
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f)
                        },
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isGoldLeader) {
                                extended.goldStreakActiveBorder
                            } else {
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                            }
                        ),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = "\u2605 +$bonusLabel bonus",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFeatureSettings = "tnum"
                            ),
                            fontWeight = FontWeight.SemiBold,
                            color = if (isGoldLeader) {
                                extended.goldStreakActiveInk
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                when (stripMode) {
                    LeaderboardStripMode.TODAY_MATRIX -> {
                        HorizontalDivider(
                            color = if (isGoldLeader) {
                                extended.goldDivider
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            }
                        )
                        TodayPrayerMatrixStrip(
                            entry = entry,
                            isGoldLeader = isGoldLeader,
                            isHistoricalSnapshot = isHistoricalSnapshot,
                            snapshotDate = snapshotDate,
                            groupTodayDate = groupTodayDate,
                            viewerTimezone = viewerTimezone,
                            viewerTodayDate = viewerTodayDate,
                            fallbackZoneId = fallbackZoneId,
                            use24Hour = use24Hour,
                            abbreviatePrayers = abbreviatePrayers,
                            onSelectLog = onSelectLog
                        )
                    }

                    LeaderboardStripMode.UNCONFIGURED_LOCATION -> {
                        HorizontalDivider(
                            color = if (isGoldLeader) {
                                extended.goldDivider
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            }
                        )
                        Text(
                            text = "Prayer location not configured",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isGoldLeader) {
                                extended.goldMutedInk
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    LeaderboardStripMode.COMPLETED_MONTH_POINTS -> {
                        HorizontalDivider(
                            color = if (isGoldLeader) {
                                extended.goldDivider
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            }
                        )
                        CompletedMonthPointsStrip(
                            entry = entry,
                            monthPointsHeader = completedMonthHeader,
                            isGoldLeader = isGoldLeader,
                            abbreviatePrayers = abbreviatePrayers
                        )
                    }

                    LeaderboardStripMode.NONE -> Unit
                }
            }
        }
    }
}

@Composable
private fun LeaderCardEyebrow(
    isMonthComplete: Boolean,
    isHistoricalSnapshot: Boolean,
    snapshotDate: LocalDate,
    leadMargin: Int?
) {
    val extended = LocalSalawatExtendedColors.current
    val marginLabel = remember(leadMargin, isMonthComplete) {
        formatLeaderMarginLabel(leadMargin, isMonthComplete)
    }
    val eyebrowText = remember(isMonthComplete, isHistoricalSnapshot, snapshotDate) {
        when {
            isMonthComplete -> "MONTH WINNER"
            isHistoricalSnapshot -> "LEADER \u00B7 ${formatLeaderboardEyebrowDate(snapshotDate)}"
            else -> "LEADER"
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = extended.goldEyebrowBg,
            border = BorderStroke(1.dp, extended.goldEyebrowBorder),
            shape = RoundedCornerShape(999.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(
                        if (isMonthComplete) R.drawable.ic_trophy else R.drawable.ic_crown
                    ),
                    contentDescription = null,
                    tint = extended.goldEyebrowInk,
                    modifier = Modifier.size(11.dp)
                )
                Text(
                    text = eyebrowText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.5.sp,
                        letterSpacing = 0.5.sp
                    ),
                    fontWeight = FontWeight.Bold,
                    color = extended.goldEyebrowInk,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        if (marginLabel != null) {
            Text(
                text = marginLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = extended.goldLeadInk,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun RankBadge(
    rank: Int,
    isGoldLeader: Boolean,
    isMonthComplete: Boolean
) {
    val extended = LocalSalawatExtendedColors.current
    if (isGoldLeader) {
        val rankDescription = if (isMonthComplete) {
            "Rank 1, Month Winner"
        } else {
            "Rank 1, Current Leader"
        }
        Surface(
            modifier = Modifier.semantics { contentDescription = rankDescription },
            color = extended.goldRankBadgeBg,
            border = BorderStroke(1.dp, extended.goldRankBadgeBorder),
            shape = RoundedCornerShape(8.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_crown),
                    contentDescription = null,
                    tint = extended.goldRankBadgeInk,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = "#$rank",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = extended.goldRankBadgeInk,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    } else {
        Surface(
            color = MaterialTheme.colorScheme.primary,
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(
                text = "#$rank",
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun MultiplierBadge(
    multiplierPct: Int,
    isBoosted: Boolean,
    isGoldLeader: Boolean
) {
    val extended = LocalSalawatExtendedColors.current
    val bg = when {
        isGoldLeader && isBoosted -> extended.goldStreakActiveBg
        isGoldLeader -> extended.goldChipMutedBg
        isBoosted -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fg = when {
        isGoldLeader && isBoosted -> extended.goldStreakActiveInk
        isGoldLeader -> extended.goldChipMutedInk
        isBoosted -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val border = if (isGoldLeader && isBoosted) {
        BorderStroke(1.dp, extended.goldStreakActiveBorder)
    } else {
        null
    }
    Surface(
        color = bg,
        border = border,
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = formatMultiplierPct(multiplierPct),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1,
            softWrap = false
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrayerMatrixLegendStrip(
    hasLiveSlots: Boolean,
    isHistoricalSnapshot: Boolean = false
) {
    val extended = LocalSalawatExtendedColors.current
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        LegendSwatchItem(
            label = "On Time",
            fillColor = MaterialTheme.colorScheme.primaryContainer,
            borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        )
        LegendSwatchItem(
            label = "Late",
            fillColor = extended.lateContainer,
            borderColor = extended.lateBorder
        )
        LegendSwatchItem(
            label = "Later",
            fillColor = MaterialTheme.colorScheme.errorContainer,
            borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
        )
        if (isHistoricalSnapshot) {
            LegendSwatchItem(
                label = "Missed",
                fillColor = extended.tileMissedBg,
                borderColor = extended.tileMissedBorder
            )
        } else if (hasLiveSlots) {
            LegendSwatchItem(
                label = "Open",
                fillColor = extended.tileOpenBg,
                borderColor = extended.tileOpenBorder
            )
            LegendSwatchItem(
                label = "Missed",
                fillColor = extended.tileMissedBg,
                borderColor = extended.tileMissedBorder
            )
            LegendSwatchItem(
                label = "Upcoming",
                fillColor = extended.tileUpcomingBg,
                borderColor = extended.tileUpcomingBorder
            )
        } else {
            LegendSwatchItem(
                label = "Not Logged",
                fillColor = MaterialTheme.colorScheme.surfaceContainerLow,
                borderColor = MaterialTheme.colorScheme.outlineVariant
            )
        }
    }
}

@Composable
private fun LegendSwatchItem(
    label: String,
    fillColor: Color,
    borderColor: Color
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(fillColor)
                .drawBehind {
                    drawCircle(
                        color = borderColor,
                        radius = size.minDimension / 2f - 0.6.dp.toPx(),
                        style = Stroke(width = 1.2.dp.toPx())
                    )
                }
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun TodayPrayerMatrixStrip(
    entry: LeaderboardEntry,
    isGoldLeader: Boolean,
    isHistoricalSnapshot: Boolean,
    snapshotDate: LocalDate,
    groupTodayDate: LocalDate,
    viewerTimezone: String,
    viewerTodayDate: LocalDate,
    fallbackZoneId: ZoneId,
    use24Hour: Boolean,
    abbreviatePrayers: Boolean,
    onSelectLog: (GroupPrayerLogItem) -> Unit
) {
    val extended = LocalSalawatExtendedColors.current
    val memberZoneId = remember(entry.memberTimezone, fallbackZoneId) {
        safeZoneIdOrDefault(entry.memberTimezone, fallbackZoneId)
    }
    val prayersByName = remember(entry.todayPrayers) {
        entry.todayPrayers.associateBy { it.prayer }
    }
    val slotsByName = remember(entry.todayPrayerSlots) {
        entry.todayPrayerSlots.associateBy { it.prayer }
    }
    val progress = remember(entry.todayPrayers) {
        computeTodayMatrixProgress(entry.todayPrayers)
    }
    val stripHeaderLabel = remember(isHistoricalSnapshot, entry.todayPrayerDate, snapshotDate, groupTodayDate) {
        if (isHistoricalSnapshot) {
            val targetDate = parseIsoLocalDateOrNull(entry.todayPrayerDate) ?: snapshotDate
            formatLeaderboardBarDate(targetDate, groupTodayDate)
        } else {
            "Today"
        }
    }
    val contextChip = remember(
        isHistoricalSnapshot,
        entry.memberTimezone,
        viewerTimezone,
        entry.todayPrayerDate,
        viewerTodayDate
    ) {
        if (isHistoricalSnapshot) {
            if (isDifferentTimezone(entry.memberTimezone, viewerTimezone) && !entry.memberTimezone.isNullOrBlank()) {
                formatShortTimezoneLabel(entry.memberTimezone).takeIf { it.isNotEmpty() }
            } else {
                null
            }
        } else {
            formatTodayContextChip(
                memberTimezone = entry.memberTimezone,
                viewerTimezone = viewerTimezone,
                todayPrayerDate = entry.todayPrayerDate,
                viewerLocalDate = viewerTodayDate
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Micro-header: Today or Historical Date [+ conditional tz/cross-date chip] | X/5 or ★ 5/5
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stripHeaderLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isGoldLeader) {
                        extended.goldMutedInk
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false
                )
                if (contextChip != null) {
                    Surface(
                        color = if (isGoldLeader) {
                            extended.goldChipMutedBg
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = contextChip,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            ),
                            color = if (isGoldLeader) {
                                extended.goldChipMutedInk
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (progress.allFiveOnTime) {
                Surface(
                    color = if (isGoldLeader) {
                        extended.goldStreakActiveBg
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isGoldLeader) {
                            extended.goldStreakActiveBorder
                        } else {
                            MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                        }
                    ),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = "\u2605 5/5",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Bold,
                        color = if (isGoldLeader) {
                            extended.goldStreakActiveInk
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                }
            } else {
                Text(
                    text = "${progress.loggedCount}/5",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = if (isGoldLeader) {
                        extended.goldMutedInk
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        // 5-column equal-width Daily Prayer Matrix
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            PrayerName.entries.forEach { prayer ->
                val log = prayersByName[prayer]
                val slot = slotsByName[prayer]
                DailyMatrixTile(
                    memberName = entry.displayName,
                    prayer = prayer,
                    log = log,
                    slot = slot,
                    isGoldLeader = isGoldLeader,
                    memberZoneId = memberZoneId,
                    use24Hour = use24Hour,
                    abbreviate = abbreviatePrayers,
                    onClick = if (log != null) {
                        { onSelectLog(log) }
                    } else {
                        null
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun DailyMatrixTile(
    memberName: String,
    prayer: PrayerName,
    log: GroupPrayerLogItem?,
    slot: TodayPrayerSlot?,
    isGoldLeader: Boolean,
    memberZoneId: ZoneId,
    use24Hour: Boolean,
    abbreviate: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val extended = LocalSalawatExtendedColors.current
    val tileShape = RoundedCornerShape(8.dp)
    val tileState = remember(log, slot) { resolveMatrixTileState(log, slot) }

    val bgColor: Color
    val borderColor: Color
    val textColor: Color
    val isDashed = tileState == MatrixTileVisualState.EMPTY || tileState == MatrixTileVisualState.UPCOMING
    val borderWidth = if (tileState == MatrixTileVisualState.OPEN) 1.5.dp else 1.dp

    when (tileState) {
        MatrixTileVisualState.ON_TIME_GRACE -> {
            bgColor = if (isGoldLeader) extended.goldTileGraceBg else MaterialTheme.colorScheme.primaryContainer
            borderColor = if (isGoldLeader) extended.goldTileGraceBorder else MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
            textColor = if (isGoldLeader) extended.goldTileGraceInk else MaterialTheme.colorScheme.onPrimaryContainer
        }
        MatrixTileVisualState.ON_TIME_DECAY -> {
            bgColor = if (isGoldLeader) extended.goldTileDecayBg else extended.onTimeDecayBg
            borderColor = if (isGoldLeader) extended.goldTileDecayBorder else MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            textColor = if (isGoldLeader) extended.goldTileDecayInk else MaterialTheme.colorScheme.onPrimaryContainer
        }
        MatrixTileVisualState.LATE -> {
            bgColor = extended.lateContainer
            borderColor = extended.lateBorder
            textColor = extended.lateOnContainer
        }
        MatrixTileVisualState.LATER_DAY -> {
            bgColor = if (isGoldLeader) extended.goldTileLaterDayBg else MaterialTheme.colorScheme.errorContainer
            borderColor = if (isGoldLeader) extended.goldTileLaterDayBorder else MaterialTheme.colorScheme.error.copy(alpha = 0.34f)
            textColor = MaterialTheme.colorScheme.onErrorContainer
        }
        MatrixTileVisualState.OPEN -> {
            bgColor = if (isGoldLeader) extended.goldTileOpenBg else extended.tileOpenBg
            borderColor = if (isGoldLeader) extended.goldTileOpenBorder else extended.tileOpenBorder
            textColor = if (isGoldLeader) extended.goldTileOpenFg else extended.tileOpenFg
        }
        MatrixTileVisualState.MISSED -> {
            bgColor = if (isGoldLeader) extended.goldTileMissedBg else extended.tileMissedBg
            borderColor = if (isGoldLeader) extended.goldTileMissedBorder else extended.tileMissedBorder
            textColor = if (isGoldLeader) extended.goldTileMissedFg else extended.tileMissedFg
        }
        MatrixTileVisualState.UPCOMING -> {
            bgColor = if (isGoldLeader) extended.goldTileUpcomingBg else extended.tileUpcomingBg
            borderColor = if (isGoldLeader) extended.goldTileUpcomingBorder else extended.tileUpcomingBorder
            textColor = if (isGoldLeader) extended.goldTileUpcomingFg else extended.tileUpcomingFg
        }
        MatrixTileVisualState.EMPTY -> {
            bgColor = if (isGoldLeader) extended.goldTileEmptyBg else MaterialTheme.colorScheme.surfaceContainerLow
            borderColor = if (isGoldLeader) extended.goldTileEmptyBorder else MaterialTheme.colorScheme.outlineVariant
            textColor = if (isGoldLeader) extended.goldTileEmptyInk else MaterialTheme.colorScheme.outline
        }
    }

    val prayerLabel = formatMatrixPrayerLabel(prayer, abbreviate)
    val statusLine = remember(log, slot) { formatMatrixTileStatusLine(log, slot) }
    val timeLine = remember(log, slot, memberZoneId, use24Hour) {
        formatMatrixTileTimeLine(log, slot, memberZoneId, use24Hour)
    }
    val tileDescription = remember(memberName, prayer, log, tileState, statusLine, timeLine) {
        if (log != null) {
            val timePart = if (timeLine.isNotEmpty()) " at $timeLine" else ""
            "$memberName ${prayer.label}: ${log.timingStatus.label}, $statusLine$timePart. Tap for details"
        } else {
            when (tileState) {
                MatrixTileVisualState.OPEN -> {
                    val endPart = if (timeLine.isNotEmpty()) ", ends ${timeLine.removePrefix("\u2192")}" else ""
                    "$memberName ${prayer.label}: Open now$endPart"
                }
                MatrixTileVisualState.MISSED -> "$memberName ${prayer.label}: Missed"
                MatrixTileVisualState.UPCOMING -> "$memberName ${prayer.label}: Upcoming"
                else -> "$memberName ${prayer.label}: Not logged"
            }
        }
    }

    val tileContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 3.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
        ) {
            Text(
                text = prayerLabel,
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                letterSpacing = (-0.2).sp,
                fontWeight = FontWeight.Bold,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center
            )
            Text(
                text = statusLine,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    fontFeatureSettings = "tnum"
                ),
                fontWeight = FontWeight.Bold,
                color = textColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (timeLine.isNotEmpty()) timeLine else " ",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                    fontFeatureSettings = "tnum"
                ),
                fontWeight = FontWeight.Medium,
                color = textColor.copy(alpha = if (isDashed) 0.55f else 0.85f),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                textAlign = TextAlign.Center
            )
        }
    }

    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier.semantics { contentDescription = tileDescription },
            shape = tileShape,
            color = bgColor,
            border = BorderStroke(borderWidth, borderColor)
        ) {
            tileContent()
        }
    } else if (!isDashed) {
        // Non-interactive solid state (Open Now / Missed)
        Surface(
            modifier = modifier.semantics { contentDescription = tileDescription },
            shape = tileShape,
            color = bgColor,
            border = BorderStroke(borderWidth, borderColor)
        ) {
            tileContent()
        }
    } else {
        // Unlogged/upcoming tile: static dashed box with no ripple
        Box(
            modifier = modifier
                .clip(tileShape)
                .background(bgColor)
                .drawBehind {
                    val strokePx = 1.dp.toPx()
                    val half = strokePx / 2f
                    val radiusPx = 8.dp.toPx()
                    drawRoundRect(
                        color = borderColor,
                        topLeft = Offset(half, half),
                        size = Size(
                            width = (size.width - strokePx).coerceAtLeast(0f),
                            height = (size.height - strokePx).coerceAtLeast(0f)
                        ),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                        style = Stroke(
                            width = strokePx,
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(4.dp.toPx(), 3.dp.toPx()),
                                0f
                            )
                        )
                    )
                }
                .semantics { contentDescription = tileDescription }
        ) {
            tileContent()
        }
    }
}

@Composable
private fun CompletedMonthPointsStrip(
    entry: LeaderboardEntry,
    monthPointsHeader: String,
    isGoldLeader: Boolean,
    abbreviatePrayers: Boolean
) {
    val extended = LocalSalawatExtendedColors.current
    val onTimePct = remember(entry.onTimeCount, entry.prayersLogged) {
        computeOnTimePercentage(entry.onTimeCount, entry.prayersLogged)
    }
    val headerInk = if (isGoldLeader) {
        extended.goldMutedInk
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = monthPointsHeader,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = headerInk,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = "$onTimePct% on-time",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = headerInk,
                maxLines = 1,
                softWrap = false
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            PrayerName.entries.forEach { prayer ->
                val pts = entry.perPrayerPoints[prayer] ?: 0
                val formattedPts = formatLeaderboardPoints(pts)
                val tileBg = if (isGoldLeader) {
                    extended.goldPastTileBg
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                }
                val tileBorder = if (isGoldLeader) {
                    extended.goldPastTileBorder
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                }
                val tileInk = if (isGoldLeader) {
                    extended.goldPastTileInk
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
                val tileMuted = if (isGoldLeader) {
                    extended.goldMutedInk
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .semantics {
                            contentDescription = "${prayer.label}: $formattedPts points"
                        },
                    shape = RoundedCornerShape(8.dp),
                    color = tileBg,
                    border = BorderStroke(1.dp, tileBorder)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 3.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
                    ) {
                        Text(
                            text = formatMatrixPrayerLabel(prayer, abbreviatePrayers),
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                            letterSpacing = (-0.2).sp,
                            fontWeight = FontWeight.Bold,
                            color = tileInk,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = formattedPts,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                lineHeight = 13.sp,
                                fontFeatureSettings = "tnum"
                            ),
                            fontWeight = FontWeight.Bold,
                            color = tileInk,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "pts",
                            fontSize = 9.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = tileMuted,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberIsReducedMotion(): Boolean {
    if (LocalInspectionMode.current) return true
    val context = LocalContext.current
    return remember(context) {
        try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Refined 2-layer metallic-satin ambient radiance painted behind the `#1` leader card content,
 * anchored dynamically to the leader's avatar center:
 * - Layer 1: Wide serene breathing radial golden glow (~6.5s).
 * - Layer 2: Slowly rotating (~20s) broad asymmetric champagne-gold sweep masked radially via
 *   `BlendMode.DstIn` inside an offscreen layer so it feathers cleanly to 0 with zero hard edge.
 * When animator duration scale is 0 (or in preview), paints only the calm static radial glow.
 */
@Composable
private fun rememberLeaderSatinShineModifier(
    avatarCenterInCard: Offset?,
    isDark: Boolean
): Modifier {
    val reducedMotion = rememberIsReducedMotion()
    if (reducedMotion) {
        return Modifier.drawBehind {
            if (size.width <= 0f || size.height <= 0f) return@drawBehind
            val center = avatarCenterInCard ?: Offset(72.dp.toPx(), 58.dp.toPx())
            val radius = (maxOf(size.width, size.height) * 0.86f).coerceAtLeast(1f)
            val stops = if (isDark) {
                arrayOf(
                    0.00f to Color(0xFFF4C868).copy(alpha = 0.22f),
                    0.40f to Color(0xFFE9BA58).copy(alpha = 0.10f),
                    0.76f to Color(0xFFD49C2F).copy(alpha = 0.03f),
                    1.00f to Color.Transparent
                )
            } else {
                arrayOf(
                    0.00f to Color(0xFFFFFDF0).copy(alpha = 0.68f),
                    0.38f to Color(0xFFE8B234).copy(alpha = 0.16f),
                    0.76f to Color(0xFFDCA435).copy(alpha = 0.06f),
                    1.00f to Color.Transparent
                )
            }
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = stops,
                    center = center,
                    radius = radius
                )
            )
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "leaderCardSatinShine")
    val glowPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glowPhase"
    )
    val rayAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 20000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rayAngle"
    )

    val layerPaint = remember { Paint() }
    val sweepStops = remember(isDark) {
        if (isDark) {
            val strong = Color(0xFFFFE4A0).copy(alpha = 0.14f)
            val soft = Color(0xFFE9BA58).copy(alpha = 0.09f)
            arrayOf(
                0.00f to Color.Transparent,
                0.07f to Color.Transparent,
                0.18f to strong,
                0.31f to Color.Transparent,
                0.46f to Color.Transparent,
                0.57f to soft,
                0.68f to Color.Transparent,
                0.78f to Color.Transparent,
                0.88f to strong.copy(alpha = 0.11f),
                0.98f to Color.Transparent,
                1.00f to Color.Transparent
            )
        } else {
            val bright = Color(0xFFFFFDF2).copy(alpha = 0.42f)
            val warm = Color(0xFFE8B43C).copy(alpha = 0.18f)
            arrayOf(
                0.00f to Color.Transparent,
                0.07f to Color.Transparent,
                0.18f to bright,
                0.31f to Color.Transparent,
                0.45f to Color.Transparent,
                0.57f to warm,
                0.69f to Color.Transparent,
                0.78f to Color.Transparent,
                0.88f to bright.copy(alpha = 0.30f),
                0.98f to Color.Transparent,
                1.00f to Color.Transparent
            )
        }
    }
    val maskStops = remember {
        arrayOf(
            0.00f to Color.Black,
            0.44f to Color.Black.copy(alpha = 0.65f),
            0.76f to Color.Black.copy(alpha = 0.22f),
            0.94f to Color.Transparent,
            1.00f to Color.Transparent
        )
    }

    return Modifier.drawBehind {
        if (size.width <= 0f || size.height <= 0f) return@drawBehind
        val center = avatarCenterInCard ?: Offset(72.dp.toPx(), 58.dp.toPx())
        val baseSpan = maxOf(size.width, size.height) * 0.88f

        // Layer 1: Wide serene breathing radial warmth
        val breatheScale = 0.97f + 0.07f * glowPhase
        val breatheAlpha = 0.90f + 0.16f * glowPhase
        val glowRadius = (baseSpan * breatheScale).coerceAtLeast(1f)
        val glowStops = if (isDark) {
            arrayOf(
                0.00f to Color(0xFFF4C868).copy(alpha = (0.24f * breatheAlpha).coerceAtMost(0.30f)),
                0.38f to Color(0xFFE9BA58).copy(alpha = (0.11f * breatheAlpha).coerceAtMost(0.16f)),
                0.74f to Color(0xFFD49C2F).copy(alpha = (0.04f * breatheAlpha).coerceAtMost(0.07f)),
                1.00f to Color.Transparent
            )
        } else {
            arrayOf(
                0.00f to Color(0xFFFFFDF0).copy(alpha = (0.72f * breatheAlpha).coerceAtMost(0.82f)),
                0.36f to Color(0xFFE8B234).copy(alpha = (0.18f * breatheAlpha).coerceAtMost(0.24f)),
                0.74f to Color(0xFFDCA435).copy(alpha = (0.07f * breatheAlpha).coerceAtMost(0.11f)),
                1.00f to Color.Transparent
            )
        }
        drawRect(
            brush = Brush.radialGradient(
                colorStops = glowStops,
                center = center,
                radius = glowRadius
            )
        )

        // Layer 2: Slowly rotating broad asymmetric satin sweep feathered with radial DstIn mask
        val sweepRadius = (baseSpan * 0.98f).coerceAtLeast(1f)
        val canvas = drawContext.canvas
        canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
        try {
            rotate(degrees = rayAngle, pivot = center) {
                drawCircle(
                    brush = Brush.sweepGradient(
                        colorStops = sweepStops,
                        center = center
                    ),
                    radius = sweepRadius,
                    center = center
                )
            }
            drawRect(
                brush = Brush.radialGradient(
                    colorStops = maskStops,
                    center = center,
                    radius = sweepRadius
                ),
                topLeft = Offset.Zero,
                size = size,
                blendMode = BlendMode.DstIn
            )
        } finally {
            canvas.restore()
        }
    }
}

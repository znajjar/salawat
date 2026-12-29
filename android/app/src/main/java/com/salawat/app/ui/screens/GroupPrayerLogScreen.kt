package com.salawat.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.salawat.app.R
import com.salawat.app.data.GroupMember
import com.salawat.app.data.GroupPrayerLogItem
import com.salawat.app.data.GroupPrayerLogSort
import com.salawat.app.data.PrayerName
import com.salawat.app.data.TimingStatus
import com.salawat.app.data.formatMultiplierPct
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.BottomFadeScrim
import com.salawat.app.ui.components.PrayerLogDetailSheet
import com.salawat.app.ui.components.TimingStatusPill
import com.salawat.app.ui.components.UserAvatar
import com.salawat.app.ui.components.timingStatusStyle
import com.salawat.app.util.filterCompetingMembers
import com.salawat.app.util.formatInstantTime
import com.salawat.app.util.formatLogDateHeader
import com.salawat.app.util.formatLogTimingOffset
import com.salawat.app.util.formatPrayerDateShort
import com.salawat.app.util.formatRelativeLoggedAt
import com.salawat.app.util.formatShortTimezoneLabel
import com.salawat.app.util.groupLogItemsByDay
import com.salawat.app.util.isDifferentTimezone
import com.salawat.app.util.safeZoneIdOrDefault
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun GroupPrayerLogScreen(
    state: SalawatUiState,
    use24Hour: Boolean,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onChangeMonth: (Long) -> Unit,
    onSelectMember: (String?) -> Unit,
    onSelectPrayer: (PrayerName?) -> Unit,
    onSelectStatus: (TimingStatus?) -> Unit,
    onSelectSort: (GroupPrayerLogSort) -> Unit,
    onClearFilters: () -> Unit,
    onLoadMore: () -> Unit
) {
    val group = state.activeGroup ?: return
    val logsState = state.groupPrayerLogs
    val filter = logsState.filter
    val myId = state.currentUser?.id

    BackHandler(onBack = onClose)

    var showMemberPicker by remember { mutableStateOf(false) }
    var selectedLog by remember { mutableStateOf<GroupPrayerLogItem?>(null) }
    var now by remember { mutableStateOf(Instant.now()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            now = Instant.now()
        }
    }

    LaunchedEffect(group.id, state.selectedMonth) {
        selectedLog = null
        showMemberPicker = false
    }

    val selectedMonthStr = remember(state.selectedMonth) {
        state.selectedMonth.format(DateTimeFormatter.ofPattern("yyyy-MM"))
    }
    val hasMatchingMonthResponse = logsState.response != null && logsState.month == selectedMonthStr
    val isSelectedMonthComplete = (logsState.month == selectedMonthStr && logsState.response != null && logsState.isMonthComplete) ||
        (state.leaderboard?.month == selectedMonthStr && state.leaderboard.isMonthComplete)

    val groupTimezone = logsState.timezone ?: state.leaderboard?.timezone ?: group.timezone
    val groupZoneId = remember(groupTimezone) { safeZoneIdOrDefault(groupTimezone) }
    val viewerTimezone = state.userLocation?.timezone ?: ZoneId.systemDefault().id
    val viewerZoneId = remember(viewerTimezone) { safeZoneIdOrDefault(viewerTimezone) }
    val currentMonth = remember(groupZoneId) { YearMonth.now(groupZoneId) }
    val isCurrentMonth = state.selectedMonth == currentMonth
    val todayInViewerZone = remember(now, viewerZoneId) { now.atZone(viewerZoneId).toLocalDate() }

    val competingMembers = remember(group.members) {
        filterCompetingMembers(group.members)
    }

    LaunchedEffect(filter.userId, competingMembers) {
        if (filter.userId != null && competingMembers.none { it.userId == filter.userId }) {
            onSelectMember(null)
        }
    }

    val selectedMemberName = remember(filter.userId, competingMembers) {
        filter.userId?.let { uid ->
            competingMembers.firstOrNull { it.userId == uid }?.displayName
        }
    }

    val sections = remember(logsState.items, filter.sort, viewerZoneId) {
        groupLogItemsByDay(
            items = logsState.items,
            sort = filter.sort,
            viewerZoneId = viewerZoneId
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0.dp),
            title = {
                Column {
                    Text(
                        text = "Prayer Log",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Leaderboard"
                    )
                }
            },
            actions = {
                IconButton(
                    onClick = onRefresh,
                    enabled = !logsState.isLoading
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh prayer log"
                    )
                }
            }
        )

        // Primary filters: Members picker, Sort toggle, 3-tier Timing Status chips
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item(key = "filter_member") {
                FilterChip(
                    selected = filter.userId != null,
                    onClick = { showMemberPicker = true },
                    label = {
                        Text(
                            text = selectedMemberName ?: "Members",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Filter by member",
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    border = null
                )
            }

            item(key = "filter_sort") {
                val nextSort = if (filter.sort == GroupPrayerLogSort.RECENT) {
                    GroupPrayerLogSort.PRAYER_TIME
                } else {
                    GroupPrayerLogSort.RECENT
                }
                FilterChip(
                    selected = filter.sort != GroupPrayerLogSort.RECENT,
                    onClick = { onSelectSort(nextSort) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_sort),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = filter.sort.label,
                            maxLines = 1
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    border = null
                )
            }

            items(items = TimingStatus.entries, key = { "status_${it.apiKey}" }) { status ->
                val isSelected = filter.status == status
                val statusStyle = timingStatusStyle(status)
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectStatus(if (isSelected) null else status) },
                    label = { Text(text = status.label, maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        selectedContainerColor = statusStyle.containerColor,
                        selectedLabelColor = statusStyle.contentColor,
                        selectedLeadingIconColor = statusStyle.contentColor
                    ),
                    border = null
                )
            }
        }

        // Secondary filter row: Prayers (All, Fajr, Dhuhr, Asr, Maghrib, Isha)
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item(key = "prayer_all") {
                FilterChip(
                    selected = filter.prayer == null,
                    onClick = { onSelectPrayer(null) },
                    label = { Text("All") },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    border = null
                )
            }
            items(items = PrayerName.entries, key = { "prayer_${it.apiKey}" }) { prayer ->
                val isSelected = filter.prayer == prayer
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectPrayer(if (isSelected) null else prayer) },
                    label = { Text(prayer.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    border = null
                )
            }
        }

        // Compact live summary bar + Clear filters action
        if (hasMatchingMonthResponse || filter.hasActiveFilters) {
            val summary = logsState.summary
            val logWord = if (summary.totalLogs == 1) "log" else "logs"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        hasMatchingMonthResponse ->
                            "Showing ${formatLogNumber(summary.totalLogs)} $logWord \u00B7 ${formatLogNumber(summary.onTimeCount)} on-time \u00B7 ${formatLogNumber(summary.totalPrayerPoints)} pts"
                        logsState.isLoading -> "Updating filters..."
                        else -> "Filtered view"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (filter.hasActiveFilters) {
                    TextButton(
                        onClick = onClearFilters,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Text(
                            text = "Clear",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }

        if (logsState.isLoading && logsState.items.isNotEmpty()) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            )
        }

        if (logsState.errorMessage != null && logsState.items.isNotEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = logsState.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    TextButton(
                        onClick = onRefresh,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = "Retry",
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when {
                logsState.isLoading && logsState.items.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Loading prayer log...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                logsState.errorMessage != null && logsState.items.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Couldn't load prayer log",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = logsState.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    textAlign = TextAlign.Center
                                )
                                FilledTonalButton(onClick = onRefresh) {
                                    Text("Retry")
                                }
                            }
                        }
                    }
                }

                !logsState.isLoading && logsState.items.isEmpty() -> {
                    val monthLabel = state.selectedMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp)
                            .padding(bottom = 92.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = if (filter.hasActiveFilters) {
                                    "No logs match these filters"
                                } else {
                                    "No prayers logged in $monthLabel yet."
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = if (filter.hasActiveFilters) {
                                    "Try adjusting or clearing your filters to see more group activity."
                                } else {
                                    "Prayers logged by members of ${group.name} will appear here automatically."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            if (filter.hasActiveFilters) {
                                FilledTonalButton(onClick = onClearFilters) {
                                    Text("Clear filters")
                                }
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 92.dp)
                    ) {
                        sections.forEach { section ->
                            stickyHeader(key = "header_${filter.sort.apiKey}_${section.date}") {
                                PrayerLogDateStickyHeader(
                                    date = section.date,
                                    today = todayInViewerZone,
                                    count = section.items.size,
                                    sort = filter.sort,
                                    completedMemberCount = section.completedMemberCount
                                )
                            }

                            items(
                                items = section.items,
                                key = { it.id }
                            ) { item ->
                                PrayerLogFeedCard(
                                    item = item,
                                    isMe = item.userId == myId,
                                    sectionDate = section.date,
                                    sort = filter.sort,
                                    viewerTimezone = viewerTimezone,
                                    viewerZoneId = viewerZoneId,
                                    fallbackZoneId = groupZoneId,
                                    use24Hour = use24Hour,
                                    now = now,
                                    onClick = { selectedLog = item },
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                                )
                            }
                        }

                        if (logsState.loadMoreError != null) {
                            item(key = "load_more_error") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = logsState.loadMoreError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        textAlign = TextAlign.Center
                                    )
                                    FilledTonalButton(
                                        onClick = onLoadMore,
                                        enabled = !logsState.isLoadingMore
                                    ) {
                                        Text("Retry loading earlier logs")
                                    }
                                }
                            }
                        } else if (logsState.hasMore) {
                            item(key = "load_more_button") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    FilledTonalButton(
                                        onClick = onLoadMore,
                                        enabled = !logsState.isLoadingMore,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (logsState.isLoadingMore) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("Loading earlier logs...")
                                        } else {
                                            Text("Load earlier logs")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            BottomFadeScrim(
                modifier = Modifier.align(Alignment.BottomCenter)
            )
            FloatingMonthSelector(
                selectedMonth = state.selectedMonth,
                isCurrentMonth = isCurrentMonth,
                isMonthComplete = isSelectedMonthComplete,
                timezone = groupTimezone,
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

    if (showMemberPicker) {
        MemberFilterSheet(
            members = competingMembers,
            selectedUserId = filter.userId,
            currentUserId = myId,
            onDismiss = { showMemberPicker = false },
            onSelectMember = { uid ->
                showMemberPicker = false
                onSelectMember(uid)
            }
        )
    }

    selectedLog?.let { item ->
        PrayerLogDetailSheet(
            item = item,
            isMe = item.userId == myId,
            scoringRule = group.scoringConfig.ruleFor(item.prayer),
            viewerTimezone = viewerTimezone,
            viewerZoneId = viewerZoneId,
            fallbackZoneId = groupZoneId,
            use24Hour = use24Hour,
            now = now,
            onDismiss = { selectedLog = null }
        )
    }
}

@Composable
private fun PrayerLogDateStickyHeader(
    date: LocalDate,
    today: LocalDate,
    count: Int,
    sort: GroupPrayerLogSort,
    completedMemberCount: Int
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.background
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatLogDateHeader(date = date, today = today),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (sort) {
                        GroupPrayerLogSort.RECENT -> "$count logged"
                        GroupPrayerLogSort.PRAYER_TIME -> if (count == 1) "1 prayer" else "$count prayers"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (sort == GroupPrayerLogSort.PRAYER_TIME && completedMemberCount > 0) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = if (completedMemberCount == 1) {
                                "1 perfect \u2605"
                            } else {
                                "$completedMemberCount perfect \u2605"
                            },
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrayerLogFeedCard(
    item: GroupPrayerLogItem,
    isMe: Boolean,
    sectionDate: LocalDate,
    sort: GroupPrayerLogSort,
    viewerTimezone: String,
    viewerZoneId: ZoneId,
    fallbackZoneId: ZoneId,
    use24Hour: Boolean,
    now: Instant,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val memberZoneId = remember(item.memberTimezone, fallbackZoneId) {
        safeZoneIdOrDefault(item.memberTimezone, fallbackZoneId)
    }
    val prayedLocal = remember(item.prayedAt, memberZoneId, use24Hour) {
        formatInstantTime(item.prayedAt, memberZoneId, use24Hour)
    }
    val timingOffset = remember(item) { formatLogTimingOffset(item) }
    val showTimezonePill = remember(item.memberTimezone, viewerTimezone) {
        isDifferentTimezone(item.memberTimezone, viewerTimezone)
    }
    val timezonePillLabel = remember(item.memberTimezone) {
        item.memberTimezone?.let { formatShortTimezoneLabel(it) }.orEmpty()
    }
    val relativeLogged = remember(item.loggedAt, now, viewerZoneId) {
        formatRelativeLoggedAt(item.loggedAt, now, viewerZoneId)
    }
    val showPrayerDateHint = remember(sort, item.prayerDate, sectionDate) {
        sort == GroupPrayerLogSort.RECENT && item.prayerDate != sectionDate.toString()
    }
    val isMultiplierBoosted = item.multiplierPct > 100

    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isMe) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            },
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            UserAvatar(
                displayName = item.displayName,
                avatarUrl = item.avatarUrl,
                size = 34.dp
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                // Row 1: Display name + optional "You" pill + Prayer name (+ prayer date if different in Recent sort)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isMe) {
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "You",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    Text(
                        text = "\u00B7",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = item.prayer.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false
                    )
                    if (showPrayerDateHint) {
                        Text(
                            text = formatPrayerDateShort(item.prayerDate),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                // Row 2: Member-local prayed time + elapsed/late offset + conditional timezone pill
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$prayedLocal \u00B7 $timingOffset",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (showTimezonePill && timezonePillLabel.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = timezonePillLabel,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                // Row 3: 3-tier status chip + relative logged_at (NO inline backdate note — trust-first!)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TimingStatusPill(status = item.timingStatus)
                    if (relativeLogged.isNotEmpty()) {
                        Text(
                            text = relativeLogged,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    if (item.dayIsCompleted && item.dayCompletionBonus > 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "5/5 \u2605",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            // Right column: +pts and optional multiplier pill (>100%)
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "+${formatLogNumber(item.points)} pts",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (item.points > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false
                )
                if (isMultiplierBoosted) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = formatMultiplierPct(item.multiplierPct),
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemberFilterSheet(
    members: List<GroupMember>,
    selectedUserId: String?,
    currentUserId: String?,
    onDismiss: () -> Unit,
    onSelectMember: (String?) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Filter by Member",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = "all_members") {
                    val isSelected = selectedUserId == null
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectMember(null) },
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
                            Column {
                                Text(
                                    text = "All Members",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                Text(
                                    text = "${members.size} ${if (members.size == 1) "participant" else "participants"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                items(items = members, key = { it.userId }) { member ->
                    val isSelected = member.userId == selectedUserId
                    val isMe = member.userId == currentUserId
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectMember(member.userId) },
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
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                UserAvatar(
                                    displayName = member.displayName,
                                    avatarUrl = member.avatarUrl,
                                    size = 34.dp
                                )
                                Column {
                                    Text(
                                        text = if (isMe) "${member.displayName} (You)" else member.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                    if (!member.timezone.isNullOrBlank()) {
                                        Text(
                                            text = member.timezone,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    }
                                }
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatLogNumber(value: Int): String =
    NumberFormat.getIntegerInstance(Locale.US).format(value)

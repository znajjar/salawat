package com.salawat.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.salawat.app.data.DecayCurve
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.DayLandscapeBanner
import com.salawat.app.ui.components.UserAvatar
import com.salawat.app.util.DayLandscapeEngine
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@Composable
fun TodayPrayersScreen(
    state: SalawatUiState,
    onChangeDate: (Long) -> Unit,
    onRefresh: () -> Unit,
    onPrayedNow: (PrayerName) -> Unit,
    onLogAtTime: (PrayerName, Int, Int) -> Unit,
    onDeleteLog: (String) -> Unit,
    onSwitchGroup: () -> Unit,
    onCustomizeAvatar: () -> Unit,
    onConsumePendingTimePicker: () -> Unit = {}
) {
    val group = state.activeGroup ?: return
    val schedule = state.schedule
    val effectiveTimezone = schedule?.timezone ?: group.myLocation.timezone
    val zoneId = remember(effectiveTimezone) {
        try {
            ZoneId.of(effectiveTimezone)
        } catch (_: Exception) {
            ZoneId.systemDefault()
        }
    }
    var pickerTarget by remember { mutableStateOf<PrayerScheduleItem?>(null) }
    var now by remember { mutableStateOf(Instant.now()) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            now = Instant.now()
        }
    }

    // Automatically open the Earlier Time picker when launched from a notification action.
    LaunchedEffect(schedule, state.pendingTimePickerRequest) {
        val req = state.pendingTimePickerRequest ?: return@LaunchedEffect
        val loaded = schedule ?: return@LaunchedEffect
        if (loaded.groupId != req.groupId) return@LaunchedEffect
        if (req.prayerDate != null && loaded.date != req.prayerDate) return@LaunchedEffect
        val targetItem = loaded.prayers.firstOrNull { it.prayer == req.prayer }
        if (targetItem != null) {
            pickerTarget = targetItem
        }
        onConsumePendingTimePicker()
    }

    val isToday = state.selectedDate == LocalDate.now(zoneId)
    val totalPointsToday = schedule?.prayers?.sumOf { it.log?.points ?: 0 } ?: 0
    val completedCount = schedule?.prayers?.count { it.log != null } ?: 0
    val heroStatusPill = remember(isToday, state.selectedDate, schedule, now, completedCount) {
        if (!isToday) {
            state.selectedDate.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
        } else {
            DayLandscapeEngine.resolveActivePrayerStatus(schedule?.prayers, now)
                ?: if (completedCount == 5) "All 5 prayers logged" else null
        }
    }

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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onSwitchGroup) {
                    Text("Switch Group")
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh schedule")
                }
                state.currentUser?.let { user ->
                    UserAvatar(
                        displayName = user.displayName,
                        avatarUrl = user.avatarUrl,
                        size = 42.dp,
                        showEditBadge = true,
                        borderColor = MaterialTheme.colorScheme.primary,
                        onClick = onCustomizeAvatar
                    )
                }
            }
        }

        // Date switcher
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { onChangeDate(-1) }) {
                    Text("< Prev")
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = state.selectedDate.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (state.selectedDate == LocalDate.now(zoneId)) {
                        Text(
                            text = "Today ($effectiveTimezone)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Text(
                            text = effectiveTimezone,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(onClick = { onChangeDate(1) }) {
                    Text("Next >")
                }
            }
        }

        // Dynamic Time-of-Day Landscape Hero Banner
        DayLandscapeBanner(
            now = now,
            zoneId = zoneId,
            prayers = schedule?.prayers,
            totalPointsToday = totalPointsToday,
            completedCount = completedCount,
            statusPillText = heroStatusPill
        )

        if (schedule == null) {
            Text(
                text = "Loading prayer schedule...",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            schedule.prayers.forEach { item ->
                PrayerCard(
                    item = item,
                    zoneId = zoneId,
                    isToday = isToday,
                    isLoading = state.isLoading,
                    onPrayedNow = { onPrayedNow(item.prayer) },
                    onPickTime = { pickerTarget = item },
                    onDeleteLog = { logId -> onDeleteLog(logId) }
                )
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    pickerTarget?.let { target ->
        PrayerTimePickerDialog(
            item = target,
            zoneId = zoneId,
            onDismiss = { pickerTarget = null },
            onConfirm = { hour, minute ->
                pickerTarget = null
                onLogAtTime(target.prayer, hour, minute)
            }
        )
    }
}

@Composable
private fun PrayerCard(
    item: PrayerScheduleItem,
    zoneId: ZoneId,
    isToday: Boolean,
    isLoading: Boolean,
    onPrayedNow: () -> Unit,
    onPickTime: () -> Unit,
    onDeleteLog: (String) -> Unit
) {
    val timeFmt = remember { DateTimeFormatter.ofPattern("HH:mm") }
    val startLocal = remember(item.windowStart, zoneId) {
        formatInstant(item.windowStart, zoneId, timeFmt)
    }
    val endLocal = remember(item.windowEnd, zoneId) {
        formatInstant(item.windowEnd, zoneId, timeFmt)
    }
    val log = item.log

    val curveLabel = when (val c = item.rule.curve) {
        is DecayCurve.Linear -> "Linear"
        is DecayCurve.Flat -> "Flat"
        is DecayCurve.Power -> "Power (${c.exponent})"
        is DecayCurve.Stepped -> "Stepped"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (log != null) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surface
            },
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = item.prayer.label,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Window: $startLocal – $endLocal",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${item.rule.maxPoints}→${item.rule.minPoints} pts • ${item.rule.graceMinutes}m grace • $curveLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (log != null) {
                    Surface(
                        color = if (log.isLate) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            text = "+${log.points} pts",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            fontWeight = FontWeight.Bold,
                            color = if (log.isLate) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        )
                    }
                }
            }

            if (log != null) {
                val prayedLocal = formatInstant(log.prayedAt, zoneId, timeFmt)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (log.isLate) {
                            "Logged at $prayedLocal (Late)"
                        } else {
                            "Prayed at $prayedLocal"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = onPickTime, enabled = !isLoading) {
                            Text("Edit Time")
                        }
                        IconButton(onClick = { onDeleteLog(log.id) }, enabled = !isLoading) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove log")
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isToday) {
                        Button(
                            onClick = onPrayedNow,
                            enabled = !isLoading,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Prayed Now")
                        }
                    }
                    OutlinedButton(
                        onClick = onPickTime,
                        enabled = !isLoading,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isToday) "Earlier Time" else "Log Time")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrayerTimePickerDialog(
    item: PrayerScheduleItem,
    zoneId: ZoneId,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit
) {
    val initialTime = remember(item, zoneId) {
        val refIso = item.log?.prayedAt ?: item.windowStart
        try {
            ZonedDateTime.ofInstant(Instant.parse(refIso), zoneId).toLocalTime()
        } catch (_: Exception) {
            ZonedDateTime.now(zoneId).toLocalTime()
        }
    }
    val pickerState = rememberTimePickerState(
        initialHour = initialTime.hour,
        initialMinute = initialTime.minute,
        is24Hour = true
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("When did you pray ${item.prayer.label}?") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TimePicker(state = pickerState)
                Text(
                    text = "Timezone: ${zoneId.id}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(pickerState.hour, pickerState.minute) }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun formatInstant(iso: String, zoneId: ZoneId, fmt: DateTimeFormatter): String =
    try {
        ZonedDateTime.ofInstant(Instant.parse(iso), zoneId).format(fmt)
    } catch (_: Exception) {
        iso
    }

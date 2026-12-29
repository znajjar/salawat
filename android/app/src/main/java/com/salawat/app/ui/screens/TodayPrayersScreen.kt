package com.salawat.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.data.TimingStatus
import com.salawat.app.data.WorldCities
import com.salawat.app.ui.SalawatUiState
import com.salawat.app.ui.components.BottomFadeScrim
import com.salawat.app.ui.components.DayLandscapeBanner
import com.salawat.app.ui.components.LocationEditorFields
import com.salawat.app.ui.components.PrayerStreakCard
import com.salawat.app.ui.components.UserAvatar
import com.salawat.app.util.DayLandscapeEngine
import com.salawat.app.util.PrayerTimeClassification
import com.salawat.app.util.buildPrayedAtIso
import com.salawat.app.util.classifyPrayedAtIso
import com.salawat.app.util.formatInstantTime
import com.salawat.app.util.parseIsoInstantOrNull
import com.salawat.app.util.resolveInitialPrayedDate
import com.salawat.app.util.resolvePrayerLogTimingStatus
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

@Composable
fun TodayPrayersScreen(
    state: SalawatUiState,
    use24Hour: Boolean = true,
    onChangeDate: (Long) -> Unit,
    onSelectDate: (LocalDate) -> Unit = {},
    onRefresh: () -> Unit,
    onPrayedNow: (PrayerName) -> Unit,
    onLogAtTime: (PrayerName, LocalDate, Int, Int) -> Unit,
    onDeleteLog: (String) -> Unit,
    onSaveMyLocation: (
        lat: Double,
        lon: Double,
        tz: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ) -> Unit,
    onOpenLocationSettings: () -> Unit,
    onCustomizeAvatar: () -> Unit,
    onConsumePendingTimePicker: () -> Unit = {}
) {
    val schedule = state.schedule
    val streak = schedule?.streak ?: state.streak
    val location = schedule?.location ?: state.userLocation
    val locationConfigured = schedule?.locationConfigured ?: (location != null)
    val effectiveTimezone = schedule?.timezone ?: location?.timezone ?: ZoneId.systemDefault().id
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
            delay(15_000L)
            now = Instant.now()
        }
    }

    // Automatically open the Earlier Time picker when launched from a notification action.
    LaunchedEffect(schedule, state.pendingTimePickerRequest) {
        val req = state.pendingTimePickerRequest ?: return@LaunchedEffect
        val loaded = schedule ?: return@LaunchedEffect
        if (!loaded.locationConfigured) {
            onConsumePendingTimePicker()
            return@LaunchedEffect
        }
        if (req.prayerDate != null && loaded.date != req.prayerDate) return@LaunchedEffect
        val targetItem = loaded.prayers.firstOrNull { it.prayer == req.prayer }
        if (targetItem != null && (targetItem.log != null || !DayLandscapeEngine.isFuturePrayer(targetItem.windowStart, now))) {
            pickerTarget = targetItem
        }
        onConsumePendingTimePicker()
    }

    val todayInZone = remember(now, zoneId) { now.atZone(zoneId).toLocalDate() }
    val isToday = state.selectedDate == todayInZone
    val activePrayerDate = remember(streak?.activePrayerDate) {
        streak?.activePrayerDate?.takeIf { it.isNotBlank() }?.let {
            try {
                LocalDate.parse(it)
            } catch (_: Exception) {
                null
            }
        }
    }
    val isActivePrayerDay = activePrayerDate != null && state.selectedDate == activePrayerDate
    val isFutureDate = state.selectedDate.isAfter(todayInZone)
    val dayEndIso = remember(schedule) {
        schedule?.prayers?.firstOrNull { it.prayer == PrayerName.ISHA }?.windowEnd
    }
    val completedCount = schedule?.prayers?.count { it.log != null } ?: 0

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
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(enabled = locationConfigured, onClick = onOpenLocationSettings)
                        .padding(vertical = 4.dp)
                ) {
                    Text(
                        text = "Today's Prayers",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
                            onClick = onCustomizeAvatar
                        )
                    }
                }
            }

            if (schedule != null && !schedule.locationConfigured) {
                InlineLocationSetupCard(
                    isSaving = state.savingLocation || state.isLoading,
                    onSaveLocation = onSaveMyLocation
                )
            } else {
                // Dynamic Time-of-Day Landscape Hero Banner
                DayLandscapeBanner(
                    now = now,
                    zoneId = zoneId,
                    prayers = schedule?.prayers,
                    completedCount = completedCount,
                    use24Hour = use24Hour,
                    isToday = isToday || isActivePrayerDay,
                    selectedDate = state.selectedDate
                )

                // Personal Prayer Streak Card (Sun-Sat tracker; strictly group-agnostic)
                if (streak != null) {
                    PrayerStreakCard(
                        streak = streak,
                        selectedDate = state.selectedDate,
                        now = now,
                        onSelectDate = onSelectDate,
                        showOpenActiveDayHint = activePrayerDate != null &&
                            activePrayerDate.isBefore(todayInZone) &&
                            !isActivePrayerDay
                    )
                }

                if (schedule == null) {
                    Text(
                        text = "Loading prayer schedule...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    schedule.prayers.forEach { item ->
                        val isFuture = DayLandscapeEngine.isFuturePrayer(item.windowStart, now)
                        PrayerCard(
                            item = item,
                            selectedDate = state.selectedDate,
                            dayEndIso = dayEndIso,
                            zoneId = zoneId,
                            use24Hour = use24Hour,
                            isCurrentPrayerDay = isToday || isActivePrayerDay,
                            isFutureDate = isFutureDate,
                            isFuture = isFuture,
                            isLoading = state.isLoading,
                            onPrayedNow = { onPrayedNow(item.prayer) },
                            onPickTime = { pickerTarget = item },
                            onDeleteLog = { logId -> onDeleteLog(logId) }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(if (locationConfigured) 84.dp else 12.dp))
        }

        if (locationConfigured) {
            BottomFadeScrim(
                modifier = Modifier.align(Alignment.BottomCenter)
            )
            FloatingDaySelector(
                selectedDate = state.selectedDate,
                isToday = isToday,
                isActivePrayerDay = isActivePrayerDay,
                effectiveTimezone = effectiveTimezone,
                onPreviousDay = { onChangeDate(-1) },
                onNextDay = { onChangeDate(1) },
                onJumpToToday = {
                    val delta = ChronoUnit.DAYS.between(state.selectedDate, todayInZone)
                    if (delta != 0L) onChangeDate(delta)
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }

    pickerTarget?.let { target ->
        key(target.prayer, use24Hour, state.selectedDate) {
            PrayerTimePickerDialog(
                item = target,
                prayerDate = state.selectedDate,
                todayInZone = todayInZone,
                dayEndIso = dayEndIso,
                zoneId = zoneId,
                now = now,
                use24Hour = use24Hour,
                onDismiss = { pickerTarget = null },
                onConfirm = { prayedDate, hour, minute ->
                    pickerTarget = null
                    onLogAtTime(target.prayer, prayedDate, hour, minute)
                }
            )
        }
    }
}

@Composable
private fun FloatingDaySelector(
    selectedDate: LocalDate,
    isToday: Boolean,
    isActivePrayerDay: Boolean,
    effectiveTimezone: String,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit,
    onJumpToToday: () -> Unit,
    canNextDay: Boolean = true,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onPreviousDay) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Previous day",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .then(
                        if (!isToday) {
                            Modifier.clickable(
                                onClickLabel = "Jump to today",
                                onClick = onJumpToToday
                            )
                        } else {
                            Modifier
                        }
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = selectedDate.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = when {
                            isToday -> "Today ($effectiveTimezone)"
                            isActivePrayerDay -> "Active Prayer Day ($effectiveTimezone)"
                            else -> effectiveTimezone
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isToday || isActivePrayerDay) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!isToday) {
                        Text(
                            text = "\u00B7 Today",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                    }
                }
            }

            IconButton(
                onClick = onNextDay,
                enabled = canNextDay
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Next day",
                    tint = if (canNextDay) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
                    }
                )
            }
        }
    }
}

@Composable
private fun InlineLocationSetupCard(
    isSaving: Boolean,
    onSaveLocation: (
        lat: Double,
        lon: Double,
        tz: String,
        method: CalculationMethodOption,
        madhab: MadhabOption
    ) -> Unit
) {
    val suggested = remember { WorldCities.suggestForTimezone(ZoneId.systemDefault().id) }
    var latText by remember { mutableStateOf(suggested.latitude.toString()) }
    var lonText by remember { mutableStateOf(suggested.longitude.toString()) }
    var tzText by remember { mutableStateOf(suggested.timezone) }
    var method by remember { mutableStateOf(suggested.suggestedMethod) }
    var madhab by remember { mutableStateOf(MadhabOption.SHAFI) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Set Your Prayer Location",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Choose your city, timezone, calculation method, and madhab to view accurate daily prayer times and log prayers. You can change this anytime in Settings.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LocationEditorFields(
                latText = latText,
                lonText = lonText,
                timezone = tzText,
                method = method,
                madhab = madhab,
                onLatChange = { latText = it },
                onLonChange = { lonText = it },
                onTimezoneChange = { tzText = it },
                onMethodChange = { method = it },
                onMadhabChange = { madhab = it }
            )

            val lat = latText.trim().replace(',', '.').toDoubleOrNull()
            val lon = lonText.trim().replace(',', '.').toDoubleOrNull()
            Button(
                onClick = {
                    if (lat != null && lon != null && tzText.isNotBlank()) {
                        onSaveLocation(lat, lon, tzText.trim(), method, madhab)
                    }
                },
                enabled = !isSaving && lat != null && lon != null && tzText.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (isSaving) "Saving..." else "Save Prayer Location")
            }
        }
    }
}

@Composable
private fun PrayerCard(
    item: PrayerScheduleItem,
    selectedDate: LocalDate,
    dayEndIso: String?,
    zoneId: ZoneId,
    use24Hour: Boolean,
    isCurrentPrayerDay: Boolean,
    isFutureDate: Boolean,
    isFuture: Boolean,
    isLoading: Boolean,
    onPrayedNow: () -> Unit,
    onPickTime: () -> Unit,
    onDeleteLog: (String) -> Unit
) {
    val startLocal = remember(item.windowStart, zoneId, use24Hour) {
        formatInstantTime(item.windowStart, zoneId, use24Hour)
    }
    val endLocal = remember(item.windowEnd, zoneId, use24Hour) {
        formatInstantTime(item.windowEnd, zoneId, use24Hour)
    }
    val log = item.log
    val timingStatus = remember(item.prayer, log, dayEndIso) {
        log?.let {
            resolvePrayerLogTimingStatus(
                prayer = item.prayer,
                isLate = it.isLate,
                prayedAtIso = it.prayedAt,
                dayEndIso = dayEndIso
            )
        }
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
                }

                if (timingStatus != null) {
                    val (badgeBg, badgeFg) = when (timingStatus) {
                        TimingStatus.ON_TIME ->
                            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                        TimingStatus.LATE ->
                            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                        TimingStatus.LATER_DAY ->
                            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                    }
                    Surface(
                        color = badgeBg,
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            text = timingStatus.label,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            fontWeight = FontWeight.Bold,
                            color = badgeFg
                        )
                    }
                }
            }

            if (log != null) {
                val prayedLocal = formatInstantTime(log.prayedAt, zoneId, use24Hour)
                val loggedDescription = remember(log, timingStatus, selectedDate, zoneId, prayedLocal, item.windowStart) {
                    val prayedInstant = parseIsoInstantOrNull(log.prayedAt)
                    when (timingStatus) {
                        TimingStatus.ON_TIME -> {
                            val elapsed = DayLandscapeEngine.formatElapsedSinceStart(item.windowStart, log.prayedAt)
                            if (elapsed != null) "Prayed at $prayedLocal ($elapsed)" else "Prayed at $prayedLocal"
                        }
                        TimingStatus.LATER_DAY -> {
                            if (prayedInstant != null) {
                                val madeUpDate = ZonedDateTime.ofInstant(prayedInstant, zoneId)
                                    .toLocalDate()
                                    .format(DateTimeFormatter.ofPattern("MMM d"))
                                "Made up $madeUpDate at $prayedLocal"
                            } else {
                                "Made up at $prayedLocal"
                            }
                        }
                        else -> {
                            if (prayedInstant != null) {
                                val prayedDateLocal = ZonedDateTime.ofInstant(prayedInstant, zoneId).toLocalDate()
                                if (prayedDateLocal.isAfter(selectedDate)) {
                                    "Logged at $prayedLocal next morning (Late)"
                                } else {
                                    "Logged at $prayedLocal (Late)"
                                }
                            } else {
                                "Logged at $prayedLocal (Late)"
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = loggedDescription,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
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
            } else if (!isFuture) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when {
                        isCurrentPrayerDay -> {
                            Button(
                                onClick = onPrayedNow,
                                enabled = !isLoading,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Prayed Now")
                            }
                            OutlinedButton(
                                onClick = onPickTime,
                                enabled = !isLoading,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Earlier Time")
                            }
                        }
                        !isFutureDate -> {
                            Button(
                                onClick = onPickTime,
                                enabled = !isLoading,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Log Time")
                            }
                            OutlinedButton(
                                onClick = onPrayedNow,
                                enabled = !isLoading,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Made Up Now")
                            }
                        }
                        else -> {
                            OutlinedButton(
                                onClick = onPickTime,
                                enabled = !isLoading,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Log Time")
                            }
                        }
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
    prayerDate: LocalDate,
    todayInZone: LocalDate,
    dayEndIso: String?,
    zoneId: ZoneId,
    now: Instant,
    use24Hour: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, Int, Int) -> Unit
) {
    val initialTime = remember(item, zoneId) {
        val refIso = item.log?.prayedAt ?: item.windowStart
        val instant = parseIsoInstantOrNull(refIso)
        if (instant != null) {
            ZonedDateTime.ofInstant(instant, zoneId).toLocalTime()
        } else {
            ZonedDateTime.now(zoneId).toLocalTime()
        }
    }
    val pickerState = rememberTimePickerState(
        initialHour = initialTime.hour,
        initialMinute = initialTime.minute,
        is24Hour = use24Hour
    )
    var selectedPrayedDate by remember(item, prayerDate, zoneId, todayInZone) {
        mutableStateOf(
            resolveInitialPrayedDate(
                prayerDate = prayerDate,
                existingPrayedAtIso = item.log?.prayedAt,
                zone = zoneId,
                todayInZone = todayInZone
            )
        )
    }
    var showDatePicker by remember { mutableStateOf(false) }

    val canPickDate = prayerDate.isBefore(todayInZone) || selectedPrayedDate != prayerDate
    val maxSelectableDate = if (todayInZone.isAfter(prayerDate)) todayInZone else prayerDate

    val previewIso = remember(
        prayerDate,
        selectedPrayedDate,
        pickerState.hour,
        pickerState.minute,
        zoneId,
        item.windowStart,
        item.windowEnd,
        dayEndIso,
        now
    ) {
        buildPrayedAtIso(
            prayerDate = prayerDate,
            hour = pickerState.hour,
            minute = pickerState.minute,
            zone = zoneId,
            windowStartIso = item.windowStart,
            windowEndIso = item.windowEnd,
            dayEndIso = dayEndIso,
            now = now,
            prayedDate = selectedPrayedDate
        )
    }
    val classification = remember(previewIso, prayerDate, zoneId, item.windowStart, item.windowEnd, dayEndIso, now) {
        classifyPrayedAtIso(
            prayedAtIso = previewIso,
            prayerDate = prayerDate,
            zone = zoneId,
            windowStartIso = item.windowStart,
            windowEndIso = item.windowEnd,
            dayEndIso = dayEndIso,
            now = now
        )
    }
    val resolvedLocalDate = remember(previewIso, zoneId, selectedPrayedDate) {
        parseIsoInstantOrNull(previewIso)
            ?.let { ZonedDateTime.ofInstant(it, zoneId).toLocalDate() }
            ?: selectedPrayedDate
    }
    val (statusLabel, statusBg, statusFg) = when (classification) {
        PrayerTimeClassification.ON_TIME -> Triple(
            "On Time",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        PrayerTimeClassification.LATE_SAME_DAY -> Triple(
            "Late · same prayer day",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        PrayerTimeClassification.LATE_SAME_DAY_NEXT_MORNING -> Triple(
            "Late · post-midnight (before next Fajr)",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        PrayerTimeClassification.LATER_DAY -> Triple(
            "Later day · ${resolvedLocalDate.format(DateTimeFormatter.ofPattern("MMM d"))}",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        PrayerTimeClassification.BEFORE_WINDOW -> Triple(
            "Before prayer window",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        PrayerTimeClassification.IN_FUTURE -> Triple(
            "Selected time is in the future",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
    }
    val canSave = classification != PrayerTimeClassification.BEFORE_WINDOW &&
        classification != PrayerTimeClassification.IN_FUTURE

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("When did you pray ${item.prayer.label}?") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (canPickDate) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(
                                    onClickLabel = "Change prayed date",
                                    onClick = { showDatePicker = true }
                                ),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DateRange,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Date prayed",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = selectedPrayedDate.format(
                                            DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "Change",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = selectedPrayedDate == prayerDate,
                                onClick = { selectedPrayedDate = prayerDate },
                                label = {
                                    Text(
                                        text = "Prayer day (${prayerDate.format(DateTimeFormatter.ofPattern("MMM d"))})",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = MaterialTheme.colorScheme.surface
                                ),
                                border = null
                            )
                            if (todayInZone.isAfter(prayerDate)) {
                                FilterChip(
                                    selected = selectedPrayedDate == todayInZone,
                                    onClick = { selectedPrayedDate = todayInZone },
                                    label = {
                                        Text(
                                            text = "Today",
                                            maxLines = 1
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = MaterialTheme.colorScheme.surface
                                    ),
                                    border = null
                                )
                            }
                        }
                    }
                }

                TimePicker(state = pickerState)

                Surface(
                    color = statusBg,
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(
                        text = statusLabel,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = statusFg
                    )
                }
                Text(
                    text = if (canPickDate) {
                        val dateLabel = resolvedLocalDate.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
                        "Logging on $dateLabel • ${zoneId.id}"
                    } else {
                        "Timezone: ${zoneId.id}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedPrayedDate, pickerState.hour, pickerState.minute) },
                enabled = canSave
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )

    if (showDatePicker) {
        val minUtcMillis = remember(prayerDate) {
            prayerDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val maxUtcMillis = remember(maxSelectableDate) {
            maxSelectableDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val initialUtcMillis = remember(selectedPrayedDate) {
            selectedPrayedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialUtcMillis,
            yearRange = prayerDate.year..maxSelectableDate.year,
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    return utcTimeMillis in minUtcMillis..maxUtcMillis
                }

                override fun isSelectableYear(year: Int): Boolean {
                    return year in prayerDate.year..maxSelectableDate.year
                }
            }
        )

        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pickedMillis = datePickerState.selectedDateMillis
                        if (pickedMillis != null) {
                            val pickedDate = Instant.ofEpochMilli(pickedMillis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            selectedPrayedDate = when {
                                pickedDate.isBefore(prayerDate) -> prayerDate
                                pickedDate.isAfter(maxSelectableDate) -> maxSelectableDate
                                else -> pickedDate
                            }
                        }
                        showDatePicker = false
                    }
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

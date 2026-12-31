package com.salawat.app.notifications

import com.salawat.app.data.PrayerName
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.util.formatEpochMillisTime
import com.salawat.app.util.formatTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs

const val DEFAULT_REMINDER_MINUTES = 15
const val MIN_REMINDER_MINUTES = 1
const val MAX_REMINDER_MINUTES = 120
const val REMINDER_PROGRESS_MAX = 1000
const val MIN_REMAINING_MILLIS_TO_NOTIFY = 10_000L
const val DEFAULT_ISHA_BEDTIME = "22:00"
const val DEFAULT_ISHA_BEDTIME_ENABLED = true
val REMINDER_PRESET_MINUTES: List<Int> = listOf(5, 10, 15, 30, 45, 60)
val ISHA_BEDTIME_PRESETS: List<String> = listOf("21:00", "21:30", "22:00", "22:30", "23:00", "00:00")

private const val RESERVED_DAILY_REFRESH_CODE = 990_001
private const val MIN_PROGRESS_UPDATE_INTERVAL_MS = 30_000L
private const val MAX_PROGRESS_UPDATE_INTERVAL_MS = 60_000L
private const val MIN_TEST_WINDOW_MINUTES = 90

data class PrayerWindowProgress(
    val max: Int,
    val elapsed: Int,
    val remainingMillis: Long,
    val totalMillis: Long,
    val percentElapsed: Int,
    val reminderZoneStart: Int
)

data class PlannedReminder(
    val requestCode: Int,
    val prayerDate: String,
    val prayer: PrayerName,
    val windowStartMillis: Long,
    val windowEndMillis: Long,
    val triggerAtMillis: Long,
    val timezone: String,
    val usedBedtime: Boolean = false,
    val bedtimeLabel: String? = null
)

fun clampReminderMinutes(minutes: Int): Int =
    minutes.coerceIn(MIN_REMINDER_MINUTES, MAX_REMINDER_MINUTES)

/**
 * Strictly parses a 24-hour `"HH:MM"` bedtime string (`00..23`, `00..59`), returning `null` if invalid.
 */
fun parseBedtimeHHMM(raw: String?): Pair<Int, Int>? {
    val trimmed = raw?.trim() ?: return null
    if (trimmed.length != 5 || trimmed[2] != ':') return null
    val hourStr = trimmed.substring(0, 2)
    val minuteStr = trimmed.substring(3, 5)
    if (!hourStr.all { it in '0'..'9' } || !minuteStr.all { it in '0'..'9' }) return null
    val hour = hourStr.toIntOrNull() ?: return null
    val minute = minuteStr.toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return hour to minute
}

fun formatBedtimeHHMM(hour: Int, minute: Int): String {
    val safeHour = hour.coerceIn(0, 23)
    val safeMinute = minute.coerceIn(0, 59)
    return String.format(Locale.US, "%02d:%02d", safeHour, safeMinute)
}

fun normalizeBedtimeHHMM(raw: String?): String {
    val parsed = parseBedtimeHHMM(raw) ?: return DEFAULT_ISHA_BEDTIME
    return formatBedtimeHHMM(parsed.first, parsed.second)
}

fun formatBedtimeLabel(hhmm: String, use24Hour: Boolean): String {
    val (hour, minute) = parseBedtimeHHMM(hhmm) ?: return hhmm
    return formatTime(hour, minute, use24Hour)
}

/**
 * Resolves a local `"HH:MM"` bedtime to an exact epoch millisecond anchored on `prayerDate`
 * in `timezone`:
 * - `hour >= 12` (evening, e.g. 21:00–23:59) -> `prayerDate`
 * - `hour < 12` (post-midnight, e.g. 00:00–03:00) -> `prayerDate + 1 day`
 */
fun resolveIshaBedtimeMillis(
    prayerDate: String,
    timezone: String,
    bedtimeHHMM: String
): Long? {
    val (hour, minute) = parseBedtimeHHMM(bedtimeHHMM) ?: return null
    val baseDate = try {
        LocalDate.parse(prayerDate.trim())
    } catch (_: Exception) {
        return null
    }
    val targetDate = if (hour >= 12) baseDate else baseDate.plusDays(1)
    return ZonedDateTime.of(targetDate, LocalTime.of(hour, minute), safeZone(timezone))
        .toInstant()
        .toEpochMilli()
}

/**
 * Computes `(triggerAtMillis, usedBedtime)` for a prayer window:
 * - For Isha with `ishaBedtimeEnabled == true`: resolves `bedtimeMillis` anchored on `prayerDate`.
 *   If `bedtimeMillis < windowEndMillis`, uses `bedtimeMillis` as the effective deadline (`usedBedtime = true`),
 *   otherwise falls back to `windowEndMillis` (`usedBedtime = false`).
 * - For all other prayers or when bedtime is disabled: uses `windowEndMillis` (`usedBedtime = false`).
 * - Trigger is always `max(windowStartMillis, effectiveDeadline - clampReminderMinutes(minutesBeforeEnd) * 60_000L)`.
 */
fun computeIshaAwareTriggerMillis(
    prayer: PrayerName,
    prayerDate: String,
    windowStartMillis: Long,
    windowEndMillis: Long,
    timezone: String,
    minutesBeforeEnd: Int,
    ishaBedtimeEnabled: Boolean,
    ishaBedtime: String
): Pair<Long, Boolean>? {
    if (windowEndMillis <= windowStartMillis) return null
    val clamped = clampReminderMinutes(minutesBeforeEnd)
    val bedtimeMillis = if (prayer == PrayerName.ISHA && ishaBedtimeEnabled) {
        resolveIshaBedtimeMillis(prayerDate, timezone, ishaBedtime)
    } else {
        null
    }
    val usedBedtime = bedtimeMillis != null && bedtimeMillis < windowEndMillis
    val effectiveDeadline = if (usedBedtime) bedtimeMillis else windowEndMillis
    val triggerAtMillis = maxOf(windowStartMillis, effectiveDeadline - clamped * 60_000L)
    return triggerAtMillis to usedBedtime
}

/**
 * Computes trigger epoch millis for a prayer-end reminder:
 * `max(windowStartMillis, windowEndMillis - minutesBeforeEnd * 60_000L)`.
 */
fun computeReminderTriggerMillis(
    windowStartMillis: Long,
    windowEndMillis: Long,
    minutesBeforeEnd: Int
): Long? {
    if (windowEndMillis <= windowStartMillis) return null
    val clamped = clampReminderMinutes(minutesBeforeEnd)
    val rawTrigger = windowEndMillis - clamped * 60_000L
    return maxOf(windowStartMillis, rawTrigger)
}

fun stableReminderRequestCode(
    prayerDate: String,
    prayer: PrayerName
): Int {
    val raw = "user|$prayerDate|${prayer.apiKey}".hashCode()
    val positive = (abs(raw.toLong()) % 900_000L).toInt() + 10_000
    return if (positive == RESERVED_DAILY_REFRESH_CODE) positive + 1 else positive
}

/**
 * Plans all future unlogged prayer-end reminders from a multi-day upcoming schedule.
 * Prayers already logged or whose reminder trigger has already passed are excluded.
 */
fun planUpcomingReminders(
    upcoming: UpcomingSchedule,
    minutesBeforeEnd: Int,
    nowMillis: Long,
    isPureSpectator: Boolean = false,
    ishaBedtimeEnabled: Boolean = DEFAULT_ISHA_BEDTIME_ENABLED,
    ishaBedtime: String = DEFAULT_ISHA_BEDTIME
): List<PlannedReminder> {
    if (isPureSpectator || !upcoming.locationConfigured) return emptyList()
    val planned = mutableListOf<PlannedReminder>()
    val clamped = clampReminderMinutes(minutesBeforeEnd)
    val normalizedBedtime = parseBedtimeHHMM(ishaBedtime)?.let { formatBedtimeHHMM(it.first, it.second) }

    for (day in upcoming.days) {
        if (!day.locationConfigured) continue
        val resolvedTz = day.timezone?.takeIf { it.isNotBlank() }
            ?: upcoming.timezone?.takeIf { it.isNotBlank() }
            ?: ZoneId.systemDefault().id
        for (item in day.prayers) {
            if (item.log != null) continue
            val startMillis = parseIsoMillis(item.windowStart) ?: continue
            val endMillis = parseIsoMillis(item.windowEnd) ?: continue
            val (triggerMillis, usedBedtime) = computeIshaAwareTriggerMillis(
                prayer = item.prayer,
                prayerDate = day.date,
                windowStartMillis = startMillis,
                windowEndMillis = endMillis,
                timezone = resolvedTz,
                minutesBeforeEnd = clamped,
                ishaBedtimeEnabled = ishaBedtimeEnabled,
                ishaBedtime = ishaBedtime
            ) ?: continue

            if (endMillis - nowMillis < MIN_REMAINING_MILLIS_TO_NOTIFY) continue
            if (triggerMillis <= nowMillis) continue

            planned.add(
                PlannedReminder(
                    requestCode = stableReminderRequestCode(day.date, item.prayer),
                    prayerDate = day.date,
                    prayer = item.prayer,
                    windowStartMillis = startMillis,
                    windowEndMillis = endMillis,
                    triggerAtMillis = triggerMillis,
                    timezone = resolvedTz,
                    usedBedtime = usedBedtime,
                    bedtimeLabel = if (usedBedtime) normalizedBedtime else null
                )
            )
        }
    }

    return planned.sortedBy { it.triggerAtMillis }
}

fun computeRemainingMinutes(windowEndMillis: Long, nowMillis: Long): Int {
    val remainingMillis = (windowEndMillis - nowMillis).coerceAtLeast(1L)
    return ((remainingMillis + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
}

/**
 * Computes determinate progress across the entire prayer window (`windowStartMillis` -> `windowEndMillis`)
 * on a `0..REMINDER_PROGRESS_MAX` scale, plus the position where the closing reminder lead-time zone starts.
 */
fun computePrayerWindowProgress(
    windowStartMillis: Long,
    windowEndMillis: Long,
    nowMillis: Long,
    minutesBeforeEnd: Int = DEFAULT_REMINDER_MINUTES,
    customTriggerMillis: Long? = null
): PrayerWindowProgress? {
    if (windowStartMillis <= 0L || windowEndMillis <= windowStartMillis) return null
    val totalMillis = windowEndMillis - windowStartMillis
    val clampedElapsedMillis = (nowMillis - windowStartMillis).coerceIn(0L, totalMillis)
    val remainingMillis = (windowEndMillis - nowMillis).coerceAtLeast(0L)
    val elapsed = ((clampedElapsedMillis * REMINDER_PROGRESS_MAX) / totalMillis)
        .toInt()
        .coerceIn(0, REMINDER_PROGRESS_MAX)
    val percentElapsed = ((clampedElapsedMillis * 100L) / totalMillis)
        .toInt()
        .coerceIn(0, 100)
    val triggerMillis = if (customTriggerMillis != null && customTriggerMillis > 0L) {
        customTriggerMillis.coerceIn(windowStartMillis, windowEndMillis)
    } else {
        computeReminderTriggerMillis(windowStartMillis, windowEndMillis, minutesBeforeEnd)
            ?: windowStartMillis
    }
    val reminderZoneStart = (((triggerMillis - windowStartMillis) * REMINDER_PROGRESS_MAX) / totalMillis)
        .toInt()
        .coerceIn(0, REMINDER_PROGRESS_MAX)
    return PrayerWindowProgress(
        max = REMINDER_PROGRESS_MAX,
        elapsed = elapsed,
        remainingMillis = remainingMillis,
        totalMillis = totalMillis,
        percentElapsed = percentElapsed,
        reminderZoneStart = reminderZoneStart
    )
}

/**
 * Computes the delay until the next silent progress-bar update tick for an active reminder,
 * or `null` when the prayer window is close enough to ending that `setTimeoutAfter` should
 * handle final expiry cleanly without scheduling another wakeup.
 */
fun computeNextProgressUpdateDelayMillis(
    windowStartMillis: Long,
    windowEndMillis: Long,
    nowMillis: Long
): Long? {
    if (windowStartMillis <= 0L || windowEndMillis <= windowStartMillis) return null
    val remainingMillis = windowEndMillis - nowMillis
    if (remainingMillis <= MIN_REMAINING_MILLIS_TO_NOTIFY + 5_000L) return null

    val totalMillis = windowEndMillis - windowStartMillis
    val onePercentMillis = totalMillis / 100L
    val stepMillis = onePercentMillis.coerceIn(
        MIN_PROGRESS_UPDATE_INTERVAL_MS,
        MAX_PROGRESS_UPDATE_INTERVAL_MS
    )
    return if (remainingMillis - stepMillis < MIN_REMAINING_MILLIS_TO_NOTIFY) {
        null
    } else {
        stepMillis
    }
}

/**
 * Builds a realistic simulated prayer window `(windowStartMillis, windowEndMillis)` for the
 * Settings test notification so users can immediately preview the live countdown and full-period
 * progress bar right at their configured reminder lead time.
 */
fun computeTestReminderWindow(
    nowMillis: Long,
    minutesBeforeEnd: Int
): Pair<Long, Long> {
    val clampedLead = clampReminderMinutes(minutesBeforeEnd)
    val totalMinutes = maxOf(MIN_TEST_WINDOW_MINUTES, clampedLead * 4)
    val windowEndMillis = nowMillis + clampedLead * 60_000L
    val windowStartMillis = windowEndMillis - totalMinutes * 60_000L
    return windowStartMillis to windowEndMillis
}

fun isPrayerLoggedInUpcomingSchedule(
    upcoming: UpcomingSchedule,
    prayerDate: String,
    prayer: PrayerName
): Boolean = upcoming.days
    .firstOrNull { it.date == prayerDate }
    ?.prayers
    ?.firstOrNull { it.prayer == prayer }
    ?.log != null

fun formatReminderTitle(prayer: PrayerName, remainingMinutes: Int): String =
    "${prayer.label} ends in $remainingMinutes min"

fun formatLiveReminderTitle(
    prayer: PrayerName,
    windowEndMillis: Long,
    timezone: String,
    use24Hour: Boolean = true,
    ishaBedtime: String? = null
): String {
    val bedtimeFormatted = if (prayer == PrayerName.ISHA) {
        ishaBedtime?.takeIf { it.isNotBlank() }?.let { formatBedtimeLabel(it, use24Hour) }
    } else {
        null
    }
    if (bedtimeFormatted != null) {
        return "${prayer.label} · Bedtime $bedtimeFormatted"
    }
    val zone = safeZone(timezone)
    val endFormatted = formatEpochMillisTime(windowEndMillis, zone, use24Hour)
    return "${prayer.label} ends at $endFormatted"
}

fun formatPrayerWindowRange(
    windowStartMillis: Long,
    windowEndMillis: Long,
    timezone: String,
    use24Hour: Boolean = true
): String {
    val zone = safeZone(timezone)
    val startFormatted = formatEpochMillisTime(windowStartMillis, zone, use24Hour)
    val endFormatted = formatEpochMillisTime(windowEndMillis, zone, use24Hour)
    return "$startFormatted – $endFormatted"
}

fun formatLiveReminderBody(
    prayer: PrayerName,
    windowStartMillis: Long,
    windowEndMillis: Long,
    timezone: String,
    use24Hour: Boolean = true,
    includeWindowRange: Boolean = true,
    ishaBedtime: String? = null
): String {
    if (windowStartMillis <= 0L || windowEndMillis <= windowStartMillis) {
        return formatReminderBody(prayer, windowEndMillis, timezone, use24Hour)
    }
    val hasBedtime = prayer == PrayerName.ISHA && !ishaBedtime.isNullOrBlank()
    if (hasBedtime) {
        val zone = safeZone(timezone)
        val endFormatted = formatEpochMillisTime(windowEndMillis, zone, use24Hour)
        return if (includeWindowRange) {
            val range = formatPrayerWindowRange(windowStartMillis, windowEndMillis, timezone, use24Hour)
            "$range · Ends at $endFormatted · Pray before bed"
        } else {
            "Ends at $endFormatted · Pray before bed"
        }
    }
    return if (includeWindowRange) {
        val range = formatPrayerWindowRange(windowStartMillis, windowEndMillis, timezone, use24Hour)
        "$range · Pray and log before time runs out."
    } else {
        "Pray and log before time runs out."
    }
}

fun formatReminderBody(
    prayer: PrayerName,
    windowEndMillis: Long,
    timezone: String,
    use24Hour: Boolean = true
): String {
    val zone = safeZone(timezone)
    val endFormatted = formatEpochMillisTime(windowEndMillis, zone, use24Hour)
    return "${prayer.label} window ends at $endFormatted. Pray and log it before time runs out."
}

fun prayedNowActionRequestCode(notificationId: Int): Int = notificationId + 1_000_000

fun earlierTimeActionRequestCode(notificationId: Int): Int = notificationId + 2_000_000

fun progressUpdateRequestCode(notificationId: Int): Int = notificationId + 3_000_000

fun dismissActionRequestCode(notificationId: Int): Int = notificationId + 4_000_000

private fun safeZone(timezone: String): ZoneId =
    try {
        ZoneId.of(timezone)
    } catch (_: Exception) {
        ZoneId.systemDefault()
    }

fun formatLoggedNotificationTitle(
    prayer: PrayerName,
    isLate: Boolean
): String = if (isLate) {
    "${prayer.label} logged (late)"
} else {
    "${prayer.label} logged"
}

fun formatLoggedNotificationBody(
    prayedAtIso: String,
    timezone: String,
    use24Hour: Boolean = true
): String {
    val zone = try {
        ZoneId.of(timezone)
    } catch (_: Exception) {
        ZoneId.systemDefault()
    }
    val epochMillis = parseIsoMillis(prayedAtIso) ?: System.currentTimeMillis()
    val hm = formatEpochMillisTime(epochMillis, zone, use24Hour)
    return "Recorded at $hm. Tap to view Today's Prayers."
}

private fun parseIsoMillis(iso: String): Long? =
    try {
        Instant.parse(iso).toEpochMilli()
    } catch (_: Exception) {
        null
    }

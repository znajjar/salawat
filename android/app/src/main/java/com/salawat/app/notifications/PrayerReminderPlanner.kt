package com.salawat.app.notifications

import com.salawat.app.data.PrayerName
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.util.formatEpochMillisTime
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

const val DEFAULT_REMINDER_MINUTES = 15
const val MIN_REMINDER_MINUTES = 1
const val MAX_REMINDER_MINUTES = 120
val REMINDER_PRESET_MINUTES: List<Int> = listOf(5, 10, 15, 30, 45, 60)

private const val RESERVED_DAILY_REFRESH_CODE = 990_001
private const val MIN_REMAINING_MILLIS_TO_NOTIFY = 10_000L

data class PlannedReminder(
    val requestCode: Int,
    val prayerDate: String,
    val prayer: PrayerName,
    val windowStartMillis: Long,
    val windowEndMillis: Long,
    val triggerAtMillis: Long,
    val timezone: String
)

fun clampReminderMinutes(minutes: Int): Int =
    minutes.coerceIn(MIN_REMINDER_MINUTES, MAX_REMINDER_MINUTES)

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
    isPureSpectator: Boolean = false
): List<PlannedReminder> {
    if (isPureSpectator || !upcoming.locationConfigured) return emptyList()
    val planned = mutableListOf<PlannedReminder>()
    val clamped = clampReminderMinutes(minutesBeforeEnd)

    for (day in upcoming.days) {
        if (!day.locationConfigured) continue
        val resolvedTz = day.timezone?.takeIf { it.isNotBlank() }
            ?: upcoming.timezone?.takeIf { it.isNotBlank() }
            ?: ZoneId.systemDefault().id
        for (item in day.prayers) {
            if (item.log != null) continue
            val startMillis = parseIsoMillis(item.windowStart) ?: continue
            val endMillis = parseIsoMillis(item.windowEnd) ?: continue
            val triggerMillis = computeReminderTriggerMillis(startMillis, endMillis, clamped) ?: continue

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
                    timezone = resolvedTz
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

fun formatReminderTitle(prayer: PrayerName, remainingMinutes: Int): String =
    "${prayer.label} ends in $remainingMinutes min"

fun formatReminderBody(
    prayer: PrayerName,
    windowEndMillis: Long,
    timezone: String,
    use24Hour: Boolean = true
): String {
    val zone = try {
        ZoneId.of(timezone)
    } catch (_: Exception) {
        ZoneId.systemDefault()
    }
    val endFormatted = formatEpochMillisTime(windowEndMillis, zone, use24Hour)
    return "${prayer.label} window ends at $endFormatted. Pray and log it before time runs out."
}

fun prayedNowActionRequestCode(notificationId: Int): Int = notificationId + 1_000_000

fun earlierTimeActionRequestCode(notificationId: Int): Int = notificationId + 2_000_000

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

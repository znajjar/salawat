package com.salawat.app.notifications

import com.salawat.app.data.PrayerName
import com.salawat.app.data.SpectatorAlertTarget
import com.salawat.app.data.UpcomingSpectatorAlerts
import com.salawat.app.util.formatEpochMillisTime
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

internal const val SPECTATOR_DAILY_REFRESH_REQUEST_CODE = 5_990_001
internal const val SPECTATOR_TEST_NOTIFICATION_ID = 5_990_099

data class PlannedSpectatorAlert(
    val requestCode: Int,
    val groupId: String,
    val groupName: String,
    val prayerDate: String,
    val prayer: PrayerName,
    val windowStartMillis: Long,
    val windowEndMillis: Long,
    val triggerAtMillis: Long,
    val minutesBeforeEnd: Int,
    val timezone: String,
    val participants: List<SpectatorAlertTarget>,
    val usedBedtime: Boolean = false,
    val ishaBedtimeLabel: String? = null
)

/**
 * Generates a stable request/notification ID in `5_010_000..5_909_999` — completely disjoint from
 * personal prayer reminder IDs (`10_000..4_909_999`) so they can never collide in AlarmManager or
 * NotificationManager.
 */
fun stableSpectatorAlertRequestCode(
    groupId: String,
    prayerDate: String,
    prayer: PrayerName,
    windowEndMillis: Long
): Int {
    val endMinuteBucket = Math.floorDiv(windowEndMillis, 60_000L)
    val raw = "spectator|$groupId|$prayerDate|${prayer.apiKey}|$endMinuteBucket".hashCode()
    return (abs(raw.toLong()) % 900_000L).toInt() + 5_010_000
}

fun spectatorProgressUpdateRequestCode(notificationId: Int): Int = notificationId + 1_000_000

fun spectatorDismissActionRequestCode(notificationId: Int): Int = notificationId + 2_000_000

fun planUpcomingSpectatorAlerts(
    upcoming: UpcomingSpectatorAlerts,
    nowMillis: Long
): List<PlannedSpectatorAlert> {
    val planned = mutableListOf<PlannedSpectatorAlert>()
    for (item in upcoming.alerts) {
        if (item.participants.isEmpty()) continue
        val startMillis = parseSpectatorIsoMillis(item.windowStart) ?: continue
        val endMillis = parseSpectatorIsoMillis(item.windowEnd) ?: continue
        val clampedMins = clampReminderMinutes(item.minutesBeforeEnd)
        val resolvedTz = item.timezone.ifBlank { ZoneId.systemDefault().id }
        val (triggerMillis, usedBedtime) = computeIshaAwareTriggerMillis(
            prayer = item.prayer,
            prayerDate = item.prayerDate,
            windowStartMillis = startMillis,
            windowEndMillis = endMillis,
            timezone = resolvedTz,
            minutesBeforeEnd = clampedMins,
            ishaBedtimeEnabled = item.ishaBedtimeEnabled,
            ishaBedtime = item.ishaBedtime
        ) ?: continue

        if (endMillis - nowMillis < MIN_REMAINING_MILLIS_TO_NOTIFY) continue
        if (triggerMillis <= nowMillis) continue

        val normalizedBedtime = if (usedBedtime) {
            parseBedtimeHHMM(item.ishaBedtime)?.let { formatBedtimeHHMM(it.first, it.second) }
        } else {
            null
        }

        planned.add(
            PlannedSpectatorAlert(
                requestCode = stableSpectatorAlertRequestCode(
                    groupId = item.groupId,
                    prayerDate = item.prayerDate,
                    prayer = item.prayer,
                    windowEndMillis = endMillis
                ),
                groupId = item.groupId,
                groupName = item.groupName,
                prayerDate = item.prayerDate,
                prayer = item.prayer,
                windowStartMillis = startMillis,
                windowEndMillis = endMillis,
                triggerAtMillis = triggerMillis,
                minutesBeforeEnd = clampedMins,
                timezone = resolvedTz,
                participants = item.participants,
                usedBedtime = usedBedtime,
                ishaBedtimeLabel = normalizedBedtime
            )
        )
    }
    return planned.sortedBy { it.triggerAtMillis }
}

fun formatSpectatorParticipantNames(names: List<String>): String {
    val clean = names.map { it.trim() }.filter { it.isNotEmpty() }
    return when (clean.size) {
        0 -> "A participant"
        1 -> clean[0]
        2 -> "${clean[0]} & ${clean[1]}"
        else -> {
            val others = clean.size - 2
            val suffix = if (others == 1) "other" else "others"
            "${clean[0]}, ${clean[1]} & $others $suffix"
        }
    }
}

fun formatSpectatorAlertTitle(names: List<String>, prayer: PrayerName): String {
    val clean = names.map { it.trim() }.filter { it.isNotEmpty() }
    val verb = if (clean.size <= 1) "hasn't" else "haven't"
    return "${formatSpectatorParticipantNames(clean)} $verb prayed ${prayer.label}"
}

fun formatSpectatorAlertBody(
    groupName: String,
    windowStartMillis: Long,
    windowEndMillis: Long,
    viewerTimezone: String = ZoneId.systemDefault().id,
    use24Hour: Boolean = true,
    includeWindowRange: Boolean = true,
    ishaBedtime: String? = null
): String {
    val zone = try {
        ZoneId.of(viewerTimezone)
    } catch (_: Exception) {
        ZoneId.systemDefault()
    }
    val endFormatted = formatEpochMillisTime(windowEndMillis, zone, use24Hour)
    val prefix = groupName.trim().takeIf { it.isNotEmpty() }
    val bedtimeFormatted = ishaBedtime?.takeIf { it.isNotBlank() }?.let {
        formatBedtimeLabel(it, use24Hour)
    }
    if (bedtimeFormatted != null) {
        if (windowStartMillis <= 0L || windowEndMillis <= windowStartMillis) {
            return listOfNotNull(prefix, "Bedtime $bedtimeFormatted", "Ends at $endFormatted")
                .joinToString(" · ")
        }
        return if (includeWindowRange) {
            val range = formatPrayerWindowRange(windowStartMillis, windowEndMillis, zone.id, use24Hour)
            listOfNotNull(prefix, "Bedtime $bedtimeFormatted", range).joinToString(" · ")
        } else {
            listOfNotNull(prefix, "Bedtime $bedtimeFormatted", "Ends at $endFormatted")
                .joinToString(" · ")
        }
    }
    if (windowStartMillis <= 0L || windowEndMillis <= windowStartMillis) {
        return if (prefix != null) "$prefix · Ends at $endFormatted" else "Ends at $endFormatted"
    }
    return if (includeWindowRange) {
        val range = formatPrayerWindowRange(windowStartMillis, windowEndMillis, zone.id, use24Hour)
        if (prefix != null) "$prefix · $range" else "$range · Ends at $endFormatted"
    } else {
        if (prefix != null) "$prefix · Ends at $endFormatted" else "Ends at $endFormatted"
    }
}

private fun parseSpectatorIsoMillis(iso: String): Long? =
    try {
        Instant.parse(iso).toEpochMilli()
    } catch (_: Exception) {
        null
    }

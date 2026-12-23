package com.salawat.app.util

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * Formats a local (hour, minute) pair into either 24-hour ("05:42", "17:30")
 * or 12-hour ("5:42 AM", "5:30 PM") display form using consistent ASCII digits.
 */
fun formatTime(hour: Int, minute: Int, use24Hour: Boolean): String {
    val safeHour = ((hour % 24) + 24) % 24
    val safeMinute = ((minute % 60) + 60) % 60
    if (use24Hour) {
        return String.format(Locale.US, "%02d:%02d", safeHour, safeMinute)
    }
    val period = if (safeHour < 12) "AM" else "PM"
    val hour12 = when (val mod = safeHour % 12) {
        0 -> 12
        else -> mod
    }
    return String.format(Locale.US, "%d:%02d %s", hour12, safeMinute, period)
}

fun formatEpochMillisTime(
    epochMillis: Long,
    zoneId: ZoneId,
    use24Hour: Boolean
): String {
    val zdt = Instant.ofEpochMilli(epochMillis).atZone(zoneId)
    return formatTime(zdt.hour, zdt.minute, use24Hour)
}

fun formatInstantTime(
    iso: String,
    zoneId: ZoneId,
    use24Hour: Boolean
): String {
    val instant = try {
        Instant.parse(iso)
    } catch (_: Exception) {
        try {
            OffsetDateTime.parse(iso).toInstant()
        } catch (_: Exception) {
            return iso
        }
    }
    val zdt = ZonedDateTime.ofInstant(instant, zoneId)
    return formatTime(zdt.hour, zdt.minute, use24Hour)
}

/**
 * Compact time representation for dense 5-column leaderboard matrix tiles:
 * - 24-hour: "05:14", "15:21"
 * - 12-hour: "5:14a", "3:21p"
 */
fun formatCompactTime(hour: Int, minute: Int, use24Hour: Boolean): String {
    val safeHour = ((hour % 24) + 24) % 24
    val safeMinute = ((minute % 60) + 60) % 60
    if (use24Hour) {
        return String.format(Locale.US, "%02d:%02d", safeHour, safeMinute)
    }
    val suffix = if (safeHour < 12) "a" else "p"
    val hour12 = when (val mod = safeHour % 12) {
        0 -> 12
        else -> mod
    }
    return String.format(Locale.US, "%d:%02d%s", hour12, safeMinute, suffix)
}

fun formatCompactInstantTime(
    iso: String,
    zoneId: ZoneId,
    use24Hour: Boolean
): String {
    val instant = try {
        Instant.parse(iso)
    } catch (_: Exception) {
        try {
            OffsetDateTime.parse(iso).toInstant()
        } catch (_: Exception) {
            return ""
        }
    }
    val zdt = ZonedDateTime.ofInstant(instant, zoneId)
    return formatCompactTime(zdt.hour, zdt.minute, use24Hour)
}

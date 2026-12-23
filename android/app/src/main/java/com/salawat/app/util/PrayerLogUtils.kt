package com.salawat.app.util

import com.salawat.app.data.DecayCurve
import com.salawat.app.data.GroupPrayerLogItem
import com.salawat.app.data.GroupPrayerLogSort
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.TimingStatus
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

fun parseIsoInstantOrNull(iso: String): Instant? =
    try {
        Instant.parse(iso)
    } catch (_: Exception) {
        try {
            OffsetDateTime.parse(iso).toInstant()
        } catch (_: Exception) {
            null
        }
    }

fun safeZoneIdOrNull(id: String?): ZoneId? {
    val trimmed = id?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return try {
        ZoneId.of(trimmed)
    } catch (_: Exception) {
        null
    }
}

fun safeZoneIdOrDefault(id: String?, fallback: ZoneId = ZoneId.systemDefault()): ZoneId =
    safeZoneIdOrNull(id) ?: fallback

/**
 * Resolves the canonical 3-tier timing status (`On Time`, `Late`, `Later Day`) matching the
 * backend `streaks::is_same_prayer_day_log` rule (`prayed_at >= isha_window_end` => `later_day`).
 */
fun resolvePrayerLogTimingStatus(
    prayer: PrayerName,
    isLate: Boolean,
    prayedAtIso: String,
    dayEndIso: String?
): TimingStatus {
    if (!isLate) return TimingStatus.ON_TIME
    val prayedInstant = parseIsoInstantOrNull(prayedAtIso)
    val dayEndInstant = dayEndIso?.let { parseIsoInstantOrNull(it) }
    if (prayedInstant != null && dayEndInstant != null && !prayedInstant.isBefore(dayEndInstant)) {
        return TimingStatus.LATER_DAY
    }
    if (prayer == PrayerName.ISHA) {
        return TimingStatus.LATER_DAY
    }
    return TimingStatus.LATE
}

/**
 * Formats a non-negative minute duration cleanly (e.g. "8m", "1h", "1h 15m", "2d 3h").
 */
fun formatDurationMinutes(minutes: Int): String {
    val safe = minutes.coerceAtLeast(0)
    if (safe < 60) return "${safe}m"
    if (safe < 1440) {
        val h = safe / 60
        val m = safe % 60
        return if (m == 0) "${h}h" else "${h}h ${m}m"
    }
    val d = safe / 1440
    val h = (safe % 1440) / 60
    return if (h == 0) "${d}d" else "${d}d ${h}h"
}

/**
 * Formats the timezone-invariant window timing offset for a prayer log row:
 * - On time at window start (0m): `"at start"`
 * - On time after start: `"+8m"`, `"+1h 15m"`
 * - Late / Later Day: `"+6m late"`, `"+1h 20m late"`, `"+2d 3h late"`
 */
fun formatLogTimingOffset(item: GroupPrayerLogItem): String {
    if (!item.isLate) {
        return if (item.elapsedMinutes <= 0) {
            "at start"
        } else {
            "+${formatDurationMinutes(item.elapsedMinutes)}"
        }
    }
    val lateMins = item.minutesLate ?: run {
        val prayed = parseIsoInstantOrNull(item.prayedAt)
        val end = parseIsoInstantOrNull(item.windowEnd)
        if (prayed != null && end != null && prayed.isAfter(end)) {
            ((Duration.between(end, prayed).seconds + 59L) / 60L).toInt().coerceAtLeast(1)
        } else {
            null
        }
    }
    return if (lateMins != null && lateMins > 0) {
        "+${formatDurationMinutes(lateMins)} late"
    } else {
        "late"
    }
}

/**
 * Calm, non-accusatory backdate caption shown ONLY inside the Log Detail sheet when `isBackdated` is true.
 */
fun formatBackdatedDelayNote(loggedDelayMinutes: Int): String =
    "Logged ${formatDurationMinutes(loggedDelayMinutes.coerceAtLeast(1))} later"

/**
 * Returns true only when [memberTimezone] is present and resolves to a different IANA zone than [viewerTimezone].
 */
fun isDifferentTimezone(memberTimezone: String?, viewerTimezone: String?): Boolean {
    val member = memberTimezone?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val viewer = viewerTimezone?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    if (member.equals(viewer, ignoreCase = true)) return false
    val memberZone = safeZoneIdOrNull(member)
    val viewerZone = safeZoneIdOrNull(viewer)
    if (memberZone != null && viewerZone != null) {
        return memberZone.id != viewerZone.id
    }
    return true
}

/**
 * Extracts a compact city/region label from an IANA timezone ID (e.g. "Europe/Warsaw" -> "Warsaw",
 * "America/New_York" -> "New York").
 */
fun formatShortTimezoneLabel(zoneId: String): String {
    val trimmed = zoneId.trim()
    if (trimmed.isEmpty()) return ""
    return trimmed.substringAfterLast('/').replace('_', ' ')
}

/**
 * Formats `logged_at` as a viewer-relative timestamp ("just now", "12m ago", "2h ago", "3d ago", or "Dec 10").
 */
fun formatRelativeLoggedAt(
    loggedAtIso: String,
    now: Instant,
    viewerZoneId: ZoneId
): String {
    val instant = parseIsoInstantOrNull(loggedAtIso) ?: return ""
    val diffSecs = Duration.between(instant, now).seconds
    return when {
        diffSecs < 60L -> "just now"
        diffSecs < 3_600L -> "${diffSecs / 60L}m ago"
        diffSecs < 86_400L -> "${diffSecs / 3_600L}h ago"
        diffSecs < 604_800L -> "${diffSecs / 86_400L}d ago"
        else -> {
            val loggedZdt = ZonedDateTime.ofInstant(instant, viewerZoneId)
            val nowZdt = ZonedDateTime.ofInstant(now, viewerZoneId)
            val pattern = if (loggedZdt.year == nowZdt.year) "MMM d" else "MMM d, yyyy"
            loggedZdt.format(DateTimeFormatter.ofPattern(pattern, Locale.US))
        }
    }
}

/**
 * Formats an ISO instant as "MMM d, 5:38 AM" / "MMM d, 05:38" in [zoneId].
 */
fun formatInstantDateTime(
    iso: String,
    zoneId: ZoneId,
    use24Hour: Boolean
): String {
    val instant = parseIsoInstantOrNull(iso) ?: return iso
    val zdt = ZonedDateTime.ofInstant(instant, zoneId)
    val dateStr = zdt.format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
    val timeStr = formatTime(zdt.hour, zdt.minute, use24Hour)
    return "$dateStr, $timeStr"
}

fun formatPrayerDateShort(prayerDate: String): String =
    try {
        LocalDate.parse(prayerDate).format(DateTimeFormatter.ofPattern("MMM d", Locale.US))
    } catch (_: Exception) {
        prayerDate
    }

fun formatPrayerDateFull(prayerDate: String): String =
    try {
        LocalDate.parse(prayerDate).format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US))
    } catch (_: Exception) {
        prayerDate
    }

fun formatLogDateHeader(
    date: LocalDate,
    today: LocalDate
): String {
    val shortFormatted = date.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US))
    return when (date) {
        today -> "Today \u00B7 $shortFormatted"
        today.minusDays(1) -> "Yesterday \u00B7 $shortFormatted"
        else -> if (date.year != today.year) {
            date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US))
        } else {
            shortFormatted
        }
    }
}

data class LogDaySection(
    val date: LocalDate,
    val items: List<GroupPrayerLogItem>,
    val completedMemberCount: Int
)

/**
 * Groups ordered log items into day sections while strictly preserving server sort order:
 * - [GroupPrayerLogSort.PRAYER_TIME]: groups by `item.prayerDate` (so post-midnight Isha stays under its prayer day).
 * - [GroupPrayerLogSort.RECENT]: groups by viewer's local calendar date of `item.loggedAt`.
 */
fun groupLogItemsByDay(
    items: List<GroupPrayerLogItem>,
    sort: GroupPrayerLogSort,
    viewerZoneId: ZoneId
): List<LogDaySection> {
    if (items.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<LocalDate, MutableList<GroupPrayerLogItem>>()
    for (item in items) {
        val date = when (sort) {
            GroupPrayerLogSort.PRAYER_TIME -> {
                try {
                    LocalDate.parse(item.prayerDate)
                } catch (_: Exception) {
                    parseIsoInstantOrNull(item.prayedAt)?.atZone(viewerZoneId)?.toLocalDate()
                        ?: LocalDate.now(viewerZoneId)
                }
            }
            GroupPrayerLogSort.RECENT -> {
                parseIsoInstantOrNull(item.loggedAt)?.atZone(viewerZoneId)?.toLocalDate()
                    ?: try {
                        LocalDate.parse(item.prayerDate)
                    } catch (_: Exception) {
                        LocalDate.now(viewerZoneId)
                    }
            }
        }
        grouped.getOrPut(date) { mutableListOf() }.add(item)
    }
    return grouped.map { (date, dayItems) ->
        val completedMembers = dayItems
            .filter { it.dayIsCompleted }
            .map { it.userId }
            .distinct()
            .size
        LogDaySection(
            date = date,
            items = dayItems,
            completedMemberCount = completedMembers
        )
    }
}

data class PrayerWindowBarMetrics(
    val windowEndFraction: Float,
    val graceFraction: Float,
    val markerFraction: Float,
    val graceMinutes: Int?,
    val isLate: Boolean
)

/**
 * Computes normalized 0..1 bar coordinates for the Log Detail prayer window visualization.
 * When on-time, the full 0..1 track represents [windowStart, windowEnd].
 * When late, 0..0.76 represents [windowStart, windowEnd] and 0.76..1.0 represents the late tail.
 */
fun computeWindowBarMetrics(
    item: GroupPrayerLogItem,
    rule: PrayerScoringRule?
): PrayerWindowBarMetrics {
    val start = parseIsoInstantOrNull(item.windowStart)
    val end = parseIsoInstantOrNull(item.windowEnd)
    val prayed = parseIsoInstantOrNull(item.prayedAt)

    val windowSecs = if (start != null && end != null) {
        Duration.between(start, end).seconds.coerceAtLeast(1L)
    } else {
        3600L
    }

    val curveHasGrace = rule != null && (rule.curve is DecayCurve.Linear || rule.curve is DecayCurve.Power)
    val effectiveGraceMinutes = if (curveHasGrace && rule.graceMinutes > 0) rule.graceMinutes else null
    val rawGraceRatio = if (effectiveGraceMinutes != null) {
        (effectiveGraceMinutes * 60.0 / windowSecs.toDouble()).coerceIn(0.0, 1.0).toFloat()
    } else {
        0f
    }

    if (!item.isLate) {
        val elapsedRatio = if (start != null && prayed != null) {
            (Duration.between(start, prayed).seconds.toDouble() / windowSecs.toDouble())
                .coerceIn(0.0, 1.0)
                .toFloat()
        } else {
            (item.elapsedMinutes * 60.0 / windowSecs.toDouble()).coerceIn(0.0, 1.0).toFloat()
        }
        return PrayerWindowBarMetrics(
            windowEndFraction = 1f,
            graceFraction = rawGraceRatio,
            markerFraction = elapsedRatio,
            graceMinutes = effectiveGraceMinutes,
            isLate = false
        )
    }

    val windowPortion = 0.76f
    val latePortion = 1f - windowPortion
    val lateMins = item.minutesLate ?: run {
        if (end != null && prayed != null && prayed.isAfter(end)) {
            ((Duration.between(end, prayed).seconds + 59L) / 60L).toInt().coerceAtLeast(1)
        } else {
            15
        }
    }
    // Smooth saturation inside the late tail so +5m sits near window end and +4h+ sits near the right edge.
    val lateProgress = (lateMins.toDouble() / (lateMins.toDouble() + 45.0)).coerceIn(0.18, 0.96).toFloat()
    return PrayerWindowBarMetrics(
        windowEndFraction = windowPortion,
        graceFraction = rawGraceRatio * windowPortion,
        markerFraction = windowPortion + latePortion * lateProgress,
        graceMinutes = effectiveGraceMinutes,
        isLate = true
    )
}

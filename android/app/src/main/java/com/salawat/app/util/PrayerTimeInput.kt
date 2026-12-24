package com.salawat.app.util

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Formats a user-selected (date, hour, minute) in the user's timezone as a strict RFC 3339
 * timestamp (always including seconds) and handles prayer time-picker edge cases:
 *  - Explicit later-day make-up: when [prayedDate] is after [prayerDate], constructs the timestamp
 *    directly on [prayedDate] without performing a post-midnight rollover onto [prayedDate] + 1.
 *  - Start-minute rounding: if the selected minute equals windowStart's minute (so :00 is <60s early), clamps to windowStart.
 *  - Post-midnight Isha: rolls forward to the next calendar day if that falls within [windowStart, windowEnd].
 *  - Post-midnight same-day late logging: when [dayEndIso] (= Isha's window_end / next Fajr) is provided,
 *    rolls post-midnight times (e.g., 01:15 AM) forward to prayerDate + 1 if they fall within [windowStart, dayEnd)
 *    and are not in the future (when [now] is provided).
 */
fun buildPrayedAtIso(
    prayerDate: LocalDate,
    hour: Int,
    minute: Int,
    zone: ZoneId,
    windowStartIso: String? = null,
    windowEndIso: String? = null,
    dayEndIso: String? = null,
    now: Instant? = null,
    prayedDate: LocalDate = prayerDate
): String {
    val selectedTime = LocalTime.of(hour, minute, 0)
    var candidate: ZonedDateTime = ZonedDateTime.of(prayedDate, selectedTime, zone)

    val windowStart = windowStartIso?.let { parseInstantOrNull(it) }
    val windowEnd = windowEndIso?.let { parseInstantOrNull(it) }
    val dayEnd = dayEndIso?.let { parseInstantOrNull(it) }

    if (windowStart != null && candidate.toInstant().isBefore(windowStart)) {
        val leadDuration = Duration.between(candidate.toInstant(), windowStart)
        val secondsEarly = leadDuration.seconds
        if (secondsEarly in 1..59) {
            candidate = ZonedDateTime.ofInstant(windowStart, zone)
        } else if (!prayedDate.isAfter(prayerDate)) {
            val nextDayCandidate = ZonedDateTime.of(prayerDate.plusDays(1), selectedTime, zone)
            val nextDayInstant = nextDayCandidate.toInstant()
            val insidePostMidnightWindow = windowEnd != null &&
                !nextDayInstant.isBefore(windowStart) &&
                !nextDayInstant.isAfter(windowEnd)
            val insidePostMidnightSamePrayerDay = leadDuration >= Duration.ofHours(4) &&
                dayEnd != null &&
                !nextDayInstant.isBefore(windowStart) &&
                nextDayInstant.isBefore(dayEnd) &&
                (now == null || !nextDayInstant.isAfter(now))

            if (insidePostMidnightWindow || insidePostMidnightSamePrayerDay) {
                candidate = nextDayCandidate
            }
        }
    }

    val offsetDateTime: OffsetDateTime = candidate.toOffsetDateTime()
    return offsetDateTime.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
}

enum class PrayerTimeClassification {
    ON_TIME,
    LATE_SAME_DAY,
    LATE_SAME_DAY_NEXT_MORNING,
    LATER_DAY,
    BEFORE_WINDOW,
    IN_FUTURE
}

/**
 * Classifies a candidate RFC 3339 timestamp produced by [buildPrayedAtIso] for live UI feedback
 * inside the prayer time picker dialog.
 */
fun classifyPrayedAtIso(
    prayedAtIso: String,
    prayerDate: LocalDate,
    zone: ZoneId,
    windowStartIso: String?,
    windowEndIso: String?,
    dayEndIso: String?,
    now: Instant
): PrayerTimeClassification {
    val instant = parseInstantOrNull(prayedAtIso) ?: return PrayerTimeClassification.ON_TIME
    if (instant.isAfter(now.plusSeconds(60))) {
        return PrayerTimeClassification.IN_FUTURE
    }
    val windowStart = windowStartIso?.let { parseInstantOrNull(it) }
    val windowEnd = windowEndIso?.let { parseInstantOrNull(it) }
    if (windowStart != null && instant.isBefore(windowStart)) {
        return PrayerTimeClassification.BEFORE_WINDOW
    }
    if (windowEnd != null && !instant.isAfter(windowEnd)) {
        return PrayerTimeClassification.ON_TIME
    }
    val localDate = ZonedDateTime.ofInstant(instant, zone).toLocalDate()
    val dayEnd = dayEndIso?.let { parseInstantOrNull(it) }
    if (dayEnd != null && !instant.isBefore(dayEnd)) {
        return PrayerTimeClassification.LATER_DAY
    }
    if (dayEnd == null && localDate.isAfter(prayerDate)) {
        return PrayerTimeClassification.LATER_DAY
    }
    return if (localDate.isAfter(prayerDate)) {
        PrayerTimeClassification.LATE_SAME_DAY_NEXT_MORNING
    } else {
        PrayerTimeClassification.LATE_SAME_DAY
    }
}

/**
 * Resolves the initial prayed date for the prayer time picker dialog:
 *  - Unlogged prayers (or unparseable timestamps) default to [prayerDate].
 *  - Existing logs preserve their local date in [zone], clamped to `[prayerDate, maxOf(prayerDate, todayInZone)]`.
 */
fun resolveInitialPrayedDate(
    prayerDate: LocalDate,
    existingPrayedAtIso: String?,
    zone: ZoneId,
    todayInZone: LocalDate
): LocalDate {
    if (existingPrayedAtIso.isNullOrBlank()) return prayerDate
    val instant = parseInstantOrNull(existingPrayedAtIso) ?: return prayerDate
    val loggedDate = ZonedDateTime.ofInstant(instant, zone).toLocalDate()
    val maxDate = if (todayInZone.isAfter(prayerDate)) todayInZone else prayerDate
    return when {
        loggedDate.isBefore(prayerDate) -> prayerDate
        loggedDate.isAfter(maxDate) -> maxDate
        else -> loggedDate
    }
}

private fun parseInstantOrNull(iso: String): Instant? =
    try {
        Instant.parse(iso)
    } catch (_: Exception) {
        try {
            OffsetDateTime.parse(iso).toInstant()
        } catch (_: Exception) {
            null
        }
    }

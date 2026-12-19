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
 * Formats a user-selected (date, hour, minute) in the group's timezone as a strict RFC 3339
 * timestamp (always including seconds) and handles two prayer time-picker edge cases:
 *  - Post-midnight Isha: rolls forward to the next calendar day if that falls within [windowStart, windowEnd].
 *  - Start-minute rounding: if the selected minute equals windowStart's minute (so :00 is <60s early), clamps to windowStart.
 */
fun buildPrayedAtIso(
    prayerDate: LocalDate,
    hour: Int,
    minute: Int,
    zone: ZoneId,
    windowStartIso: String? = null,
    windowEndIso: String? = null
): String {
    val selectedTime = LocalTime.of(hour, minute, 0)
    var candidate: ZonedDateTime = ZonedDateTime.of(prayerDate, selectedTime, zone)

    val windowStart = windowStartIso?.let { parseInstantOrNull(it) }
    val windowEnd = windowEndIso?.let { parseInstantOrNull(it) }

    if (windowStart != null && candidate.toInstant().isBefore(windowStart)) {
        val nextDayCandidate = ZonedDateTime.of(prayerDate.plusDays(1), selectedTime, zone)
        val nextDayInstant = nextDayCandidate.toInstant()
        if (windowEnd != null && !nextDayInstant.isBefore(windowStart) && !nextDayInstant.isAfter(windowEnd)) {
            candidate = nextDayCandidate
        } else {
            val secondsEarly = Duration.between(candidate.toInstant(), windowStart).seconds
            if (secondsEarly in 1..59) {
                candidate = ZonedDateTime.ofInstant(windowStart, zone)
            }
        }
    }

    val offsetDateTime: OffsetDateTime = candidate.toOffsetDateTime()
    return offsetDateTime.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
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

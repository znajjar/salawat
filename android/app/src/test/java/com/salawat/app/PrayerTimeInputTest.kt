package com.salawat.app

import com.salawat.app.util.PrayerTimeClassification
import com.salawat.app.util.buildPrayedAtIso
import com.salawat.app.util.classifyPrayedAtIso
import com.salawat.app.util.resolveInitialPrayedDate
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class PrayerTimeInputTest {
    @Test
    fun alwaysIncludesSecondsForNonUtcOffset() {
        val iso = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 18),
            hour = 5,
            minute = 30,
            zone = ZoneId.of("Asia/Riyadh")
        )
        assertEquals("2026-12-18T05:30:00+03:00", iso)
    }

    @Test
    fun alwaysIncludesSecondsForUtc() {
        val iso = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 18),
            hour = 12,
            minute = 15,
            zone = ZoneOffset.UTC
        )
        assertEquals("2026-12-18T12:15:00Z", iso)
    }

    @Test
    fun clampsExactStartMinuteToWindowStart() {
        val iso = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 18),
            hour = 5,
            minute = 42,
            zone = ZoneId.of("Asia/Riyadh"),
            windowStartIso = "2026-12-18T02:42:37Z",
            windowEndIso = "2026-12-18T04:00:00Z"
        )
        assertEquals("2026-12-18T05:42:37+03:00", iso)
    }

    @Test
    fun startMinuteClampTakesPrecedenceOverDayEndRolloverForFajr() {
        val iso = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 18),
            hour = 5,
            minute = 42,
            zone = ZoneId.of("Asia/Riyadh"),
            windowStartIso = "2026-12-18T02:42:37Z",
            windowEndIso = "2026-12-18T04:00:00Z",
            dayEndIso = "2026-12-19T02:43:00Z"
        )
        assertEquals("2026-12-18T05:42:37+03:00", iso)
    }

    @Test
    fun rollsPostMidnightIshaToNextCalendarDay() {
        val iso = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 18),
            hour = 0,
            minute = 30,
            zone = ZoneId.of("Asia/Riyadh"),
            windowStartIso = "2026-12-18T15:30:00Z", // 18:30 local
            windowEndIso = "2026-12-19T02:30:00Z"    // 05:30 local next day
        )
        assertEquals("2026-12-19T00:30:00+03:00", iso)
    }

    @Test
    fun rollsPostMidnightSameDayLateForEarlierPrayerWhenDayEndProvided() {
        val zone = ZoneId.of("Asia/Riyadh")
        val iso = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 18),
            hour = 1,
            minute = 15,
            zone = zone,
            windowStartIso = "2026-12-18T14:15:00Z", // Maghrib 17:15 local
            windowEndIso = "2026-12-18T15:30:00Z",   // 18:30 local
            dayEndIso = "2026-12-19T02:30:00Z"       // Next Fajr 05:30 local
        )
        assertEquals("2026-12-19T01:15:00+03:00", iso)

        val classification = classifyPrayedAtIso(
            prayedAtIso = iso,
            prayerDate = LocalDate.of(2026, 12, 18),
            zone = zone,
            windowStartIso = "2026-12-18T14:15:00Z",
            windowEndIso = "2026-12-18T15:30:00Z",
            dayEndIso = "2026-12-19T02:30:00Z",
            now = Instant.parse("2026-12-19T00:00:00Z") // 03:00 local
        )
        assertEquals(PrayerTimeClassification.LATE_SAME_DAY_NEXT_MORNING, classification)
    }

    @Test
    fun doesNotRollMiddayEarlyTimePastDayEnd() {
        val iso = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 18),
            hour = 11,
            minute = 30,
            zone = ZoneId.of("Asia/Riyadh"),
            windowStartIso = "2026-12-18T09:15:00Z", // Dhuhr 12:15 local
            windowEndIso = "2026-12-18T12:15:00Z",   // 15:15 local
            dayEndIso = "2026-12-19T02:30:00Z"       // Next Fajr 05:30 local
        )
        assertEquals("2026-12-18T11:30:00+03:00", iso)
    }

    @Test
    fun doesNotRollIntoFutureWhenNowProvided() {
        val iso = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 18),
            hour = 1,
            minute = 15,
            zone = ZoneId.of("Asia/Riyadh"),
            windowStartIso = "2026-12-18T14:15:00Z", // Maghrib 17:15 local
            windowEndIso = "2026-12-18T15:30:00Z",
            dayEndIso = "2026-12-19T02:30:00Z",
            now = Instant.parse("2026-12-18T17:00:00Z") // 20:00 local same evening (before midnight)
        )
        assertEquals("2026-12-18T01:15:00+03:00", iso)
    }

    @Test
    fun keepsClearlyEarlyTimeUnchangedSoBackendCanRejectIt() {
        val iso = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 18),
            hour = 5,
            minute = 0,
            zone = ZoneId.of("Asia/Riyadh"),
            windowStartIso = "2026-12-18T02:42:37Z",
            windowEndIso = "2026-12-18T04:00:00Z"
        )
        assertEquals("2026-12-18T05:00:00+03:00", iso)
    }

    @Test
    fun keepsEarlyFajrOnClosedPastDayBeforeWindowWhenDayEndAndNowProvided() {
        val zone = ZoneId.of("Asia/Riyadh")
        val date = LocalDate.of(2026, 12, 18)
        val windowStart = "2026-12-18T02:42:37Z" // 05:42:37 local
        val windowEnd = "2026-12-18T04:00:00Z"   // 07:00:00 local
        val dayEnd = "2026-12-19T02:43:00Z"      // next Fajr 05:43:00 local
        val now = Instant.parse("2026-12-19T11:00:00Z") // next day 14:00 local

        val iso = buildPrayedAtIso(
            prayerDate = date,
            hour = 5,
            minute = 0,
            zone = zone,
            windowStartIso = windowStart,
            windowEndIso = windowEnd,
            dayEndIso = dayEnd,
            now = now
        )
        assertEquals("2026-12-18T05:00:00+03:00", iso)
        assertEquals(
            PrayerTimeClassification.BEFORE_WINDOW,
            classifyPrayedAtIso(iso, date, zone, windowStart, windowEnd, dayEnd, now)
        )
    }

    @Test
    fun formatsWarsawAndAmmanOffsetsCorrectly() {
        val warsaw = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 19),
            hour = 6,
            minute = 5,
            zone = ZoneId.of("Europe/Warsaw")
        )
        val amman = buildPrayedAtIso(
            prayerDate = LocalDate.of(2026, 12, 19),
            hour = 6,
            minute = 5,
            zone = ZoneId.of("Asia/Amman")
        )
        assertEquals("2026-12-19T06:05:00+01:00", warsaw)
        assertEquals("2026-12-19T06:05:00+03:00", amman)
    }

    @Test
    fun classifiesOnTimeLateBeforeAndFutureAccurately() {
        val zone = ZoneId.of("Asia/Riyadh")
        val date = LocalDate.of(2026, 12, 18)
        val start = "2026-12-18T09:15:00Z"  // 12:15 local
        val end = "2026-12-18T12:15:00Z"    // 15:15 local
        val dayEnd = "2026-12-19T02:30:00Z" // 05:30 next day
        val now = Instant.parse("2026-12-18T18:00:00Z") // 21:00 local

        assertEquals(
            PrayerTimeClassification.ON_TIME,
            classifyPrayedAtIso("2026-12-18T12:30:00+03:00", date, zone, start, end, dayEnd, now)
        )
        assertEquals(
            PrayerTimeClassification.LATE_SAME_DAY,
            classifyPrayedAtIso("2026-12-18T16:00:00+03:00", date, zone, start, end, dayEnd, now)
        )
        assertEquals(
            PrayerTimeClassification.BEFORE_WINDOW,
            classifyPrayedAtIso("2026-12-18T11:30:00+03:00", date, zone, start, end, dayEnd, now)
        )
        assertEquals(
            PrayerTimeClassification.IN_FUTURE,
            classifyPrayedAtIso("2026-12-18T22:00:00+03:00", date, zone, start, end, dayEnd, now)
        )
    }

    @Test
    fun buildsExplicitLaterPrayedDateWithoutDoubleRollover() {
        val zone = ZoneId.of("Asia/Riyadh")
        val prayerDate = LocalDate.of(2026, 12, 18)
        val windowStart = "2026-12-18T14:15:00Z" // Maghrib 17:15 local
        val windowEnd = "2026-12-18T15:30:00Z"   // 18:30 local
        val dayEnd = "2026-12-19T02:30:00Z"      // Next Fajr 05:30 local
        val now = Instant.parse("2026-12-22T12:00:00Z")

        // Next day morning (01:15 on Dec 19): stays on Dec 19, does NOT double-roll to Dec 20
        val nextDayEarly = buildPrayedAtIso(
            prayerDate = prayerDate,
            hour = 1,
            minute = 15,
            zone = zone,
            windowStartIso = windowStart,
            windowEndIso = windowEnd,
            dayEndIso = dayEnd,
            now = now,
            prayedDate = LocalDate.of(2026, 12, 19)
        )
        assertEquals("2026-12-19T01:15:00+03:00", nextDayEarly)

        // Next day afternoon (14:20 on Dec 19)
        val nextDayAfternoon = buildPrayedAtIso(
            prayerDate = prayerDate,
            hour = 14,
            minute = 20,
            zone = zone,
            windowStartIso = windowStart,
            windowEndIso = windowEnd,
            dayEndIso = dayEnd,
            now = now,
            prayedDate = LocalDate.of(2026, 12, 19)
        )
        assertEquals("2026-12-19T14:20:00+03:00", nextDayAfternoon)

        // Multi-day later morning & evening times
        val multiDayMorning = buildPrayedAtIso(
            prayerDate = prayerDate,
            hour = 8,
            minute = 5,
            zone = zone,
            windowStartIso = windowStart,
            windowEndIso = windowEnd,
            dayEndIso = dayEnd,
            now = now,
            prayedDate = LocalDate.of(2026, 12, 21)
        )
        val multiDayEvening = buildPrayedAtIso(
            prayerDate = prayerDate,
            hour = 21,
            minute = 45,
            zone = zone,
            windowStartIso = windowStart,
            windowEndIso = windowEnd,
            dayEndIso = dayEnd,
            now = now,
            prayedDate = LocalDate.of(2026, 12, 21)
        )
        assertEquals("2026-12-21T08:05:00+03:00", multiDayMorning)
        assertEquals("2026-12-21T21:45:00+03:00", multiDayEvening)
    }

    @Test
    fun classifiesLaterDayNextMorningFutureAndOnTimeWithDayEndBoundaries() {
        val zone = ZoneId.of("Asia/Riyadh")
        val prayerDate = LocalDate.of(2026, 12, 18)
        val start = "2026-12-18T14:15:00Z"  // Maghrib 17:15 local
        val end = "2026-12-18T15:30:00Z"    // 18:30 local
        val dayEnd = "2026-12-19T02:30:00Z" // Next Fajr 05:30 local on Dec 19
        val now = Instant.parse("2026-12-22T12:00:00Z") // Dec 22 15:00 local

        // On time on prayerDate
        assertEquals(
            PrayerTimeClassification.ON_TIME,
            classifyPrayedAtIso("2026-12-18T17:45:00+03:00", prayerDate, zone, start, end, dayEnd, now)
        )

        // Pre-Fajr next morning (before dayEnd) -> LATE_SAME_DAY_NEXT_MORNING
        assertEquals(
            PrayerTimeClassification.LATE_SAME_DAY_NEXT_MORNING,
            classifyPrayedAtIso("2026-12-19T03:00:00+03:00", prayerDate, zone, start, end, dayEnd, now)
        )

        // Exact dayEnd boundary -> LATER_DAY
        assertEquals(
            PrayerTimeClassification.LATER_DAY,
            classifyPrayedAtIso("2026-12-19T05:30:00+03:00", prayerDate, zone, start, end, dayEnd, now)
        )

        // Multi-day later -> LATER_DAY
        assertEquals(
            PrayerTimeClassification.LATER_DAY,
            classifyPrayedAtIso("2026-12-21T14:00:00+03:00", prayerDate, zone, start, end, dayEnd, now)
        )

        // Fallback without dayEnd when localDate > prayerDate -> LATER_DAY
        assertEquals(
            PrayerTimeClassification.LATER_DAY,
            classifyPrayedAtIso("2026-12-20T09:00:00+03:00", prayerDate, zone, start, end, null, now)
        )

        // Later date + time exceeding now -> IN_FUTURE
        assertEquals(
            PrayerTimeClassification.IN_FUTURE,
            classifyPrayedAtIso("2026-12-22T16:30:00+03:00", prayerDate, zone, start, end, dayEnd, now)
        )
    }

    @Test
    fun resolvesInitialPrayedDatePreservingLaterDayAndClampingSafely() {
        val zone = ZoneId.of("Asia/Amman") // +03:00
        val prayerDate = LocalDate.of(2026, 12, 18)
        val today = LocalDate.of(2026, 12, 24)

        // Unlogged or malformed defaults to prayerDate
        assertEquals(prayerDate, resolveInitialPrayedDate(prayerDate, null, zone, today))
        assertEquals(prayerDate, resolveInitialPrayedDate(prayerDate, "not-iso", zone, today))

        // Existing same-day log stays on prayerDate
        assertEquals(
            prayerDate,
            resolveInitialPrayedDate(prayerDate, "2026-12-18T15:00:00+03:00", zone, today)
        )

        // Existing later-day log preserves its local date in zone (including UTC crossing midnight)
        assertEquals(
            LocalDate.of(2026, 12, 21),
            resolveInitialPrayedDate(prayerDate, "2026-12-21T10:30:00+03:00", zone, today)
        )
        assertEquals(
            LocalDate.of(2026, 12, 22),
            resolveInitialPrayedDate(prayerDate, "2026-12-21T22:30:00Z", zone, today) // 01:30 Dec 22 in Amman
        )

        // Clamps out-of-range dates safely to [prayerDate, max(prayerDate, today)]
        assertEquals(
            prayerDate,
            resolveInitialPrayedDate(prayerDate, "2026-12-17T12:00:00+03:00", zone, today)
        )
        assertEquals(
            today,
            resolveInitialPrayedDate(prayerDate, "2026-12-26T12:00:00+03:00", zone, today)
        )
    }
}

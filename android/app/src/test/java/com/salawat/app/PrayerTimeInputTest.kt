package com.salawat.app

import com.salawat.app.util.PrayerTimeClassification
import com.salawat.app.util.buildPrayedAtIso
import com.salawat.app.util.classifyPrayedAtIso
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
}

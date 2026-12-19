package com.salawat.app

import com.salawat.app.util.buildPrayedAtIso
import org.junit.Assert.assertEquals
import org.junit.Test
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
}

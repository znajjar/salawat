package com.salawat.app

import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.util.DayLandscapeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class DayLandscapeEngineTest {

    private fun makeSchedule(
        offset: String,
        times: Map<PrayerName, Pair<String, String>>
    ): List<PrayerScheduleItem> = PrayerName.entries.map { prayer ->
        val (start, end) = times.getValue(prayer)
        PrayerScheduleItem(
            prayer = prayer,
            windowStart = "2026-12-20T$start:00$offset",
            windowEnd = "2026-12-20T$end:00$offset",
            log = null
        )
    }

    @Test
    fun extractsSeasonalPrayerAnchorsFromSchedule() {
        val warsawWinter = makeSchedule(
            offset = "+01:00",
            times = mapOf(
                PrayerName.FAJR to ("05:50" to "07:45"),
                PrayerName.DHUHR to ("11:35" to "13:30"),
                PrayerName.ASR to ("13:30" to "15:25"),
                PrayerName.MAGHRIB to ("15:25" to "17:15"),
                PrayerName.ISHA to ("17:15" to "23:59")
            )
        )

        val anchors = DayLandscapeEngine.extractPrayerAnchors(
            warsawWinter,
            ZoneId.of("Europe/Warsaw")
        )
        assertEquals(350.0, anchors.fajr, 0.5)
        assertEquals(465.0, anchors.sunrise, 0.5)
        assertEquals(695.0, anchors.dhuhr, 0.5)
        assertEquals(810.0, anchors.asr, 0.5)
        assertEquals(925.0, anchors.maghrib, 0.5)
        assertEquals(1035.0, anchors.isha, 0.5)

        val frame = DayLandscapeEngine.computeFrame(925.0, anchors)
        assertEquals("Maghrib Dusk", frame.phaseLabel)
        assertTrue(frame.palette.mosqueGlow > 0.8f)
        assertTrue(frame.celestial.sunOpacity > 0.6f)
    }

    @Test
    fun fallsBackToCanonicalAnchorsWhenEmpty() {
        assertEquals(
            DayLandscapeEngine.CANONICAL_ANCHORS,
            DayLandscapeEngine.extractPrayerAnchors(null, ZoneId.of("Asia/Amman"))
        )
        assertEquals(
            DayLandscapeEngine.CANONICAL_ANCHORS,
            DayLandscapeEngine.extractPrayerAnchors(emptyList(), ZoneId.of("Asia/Amman"))
        )
    }

    @Test
    fun holdsDeepNightBeforeFajrAndWrapsAcrossMidnight() {
        val anchors = DayLandscapeEngine.CANONICAL_ANCHORS
        val atMidnight = DayLandscapeEngine.computeFrame(0.0, anchors)
        val at0130 = DayLandscapeEngine.computeFrame(90.0, anchors)
        val atWrap = DayLandscapeEngine.computeFrame(1440.0, anchors)

        assertEquals(atMidnight.palette.sky, atWrap.palette.sky)
        assertEquals(atMidnight.palette.sky, at0130.palette.sky)
        assertTrue(at0130.palette.starsOpacity > 0.9f)
        assertTrue(at0130.palette.mosqueGlow > 0.9f)
        assertEquals(0f, at0130.celestial.sunOpacity, 0.001f)
        assertTrue(at0130.celestial.moonOpacity > 0.8f)
    }

    @Test
    fun transitionsSunMoonAndLanternsAcrossDay() {
        val anchors = DayLandscapeEngine.CANONICAL_ANCHORS
        val sunrise = DayLandscapeEngine.computeFrame(anchors.sunrise, anchors)
        val dhuhr = DayLandscapeEngine.computeFrame(anchors.dhuhr, anchors)
        val asr = DayLandscapeEngine.computeFrame(anchors.asr, anchors)
        val maghrib = DayLandscapeEngine.computeFrame(anchors.maghrib, anchors)
        val isha = DayLandscapeEngine.computeFrame(anchors.isha, anchors)

        assertEquals("Dhuhr", dhuhr.phaseLabel)
        assertTrue(dhuhr.celestial.sunY < sunrise.celestial.sunY)
        assertTrue(dhuhr.celestial.sunY < asr.celestial.sunY)
        assertTrue(dhuhr.celestial.sunY < maghrib.celestial.sunY)
        assertEquals(1f, dhuhr.celestial.sunOpacity, 0.001f)
        assertEquals(0f, dhuhr.celestial.moonOpacity, 0.001f)
        assertEquals(0f, dhuhr.palette.mosqueGlow, 0.001f)

        assertEquals("Isha Night", isha.phaseLabel)
        assertEquals(0f, isha.celestial.sunOpacity, 0.001f)
        assertTrue(isha.celestial.moonOpacity > 0.8f)
        assertTrue(isha.palette.starsOpacity > 0.8f)
        assertEquals(42, DayLandscapeEngine.LANDSCAPE_STARS.size)
    }

    @Test
    fun resolvesActiveAndNextPrayerStatusLabels() {
        val schedule = makeSchedule(
            offset = "+03:00",
            times = mapOf(
                PrayerName.FAJR to ("05:00" to "06:30"),
                PrayerName.DHUHR to ("12:30" to "15:30"),
                PrayerName.ASR to ("15:30" to "18:00"),
                PrayerName.MAGHRIB to ("18:00" to "19:20"),
                PrayerName.ISHA to ("19:20" to "23:59")
            )
        )

        val duringAsr = Instant.parse("2026-12-20T16:15:00+03:00")
        assertEquals(
            "Asr • 1h 45m left",
            DayLandscapeEngine.resolveActivePrayerStatus(schedule, duringAsr)
        )

        val betweenSunriseAndDhuhr = Instant.parse("2026-12-20T10:30:00+03:00")
        assertEquals(
            "Next: Dhuhr in 2h",
            DayLandscapeEngine.resolveActivePrayerStatus(schedule, betweenSunriseAndDhuhr)
        )

        assertNull(DayLandscapeEngine.resolveActivePrayerStatus(emptyList(), duringAsr))
    }

    @Test
    fun formatsProgressSummaryAndElapsedSinceStart() {
        assertEquals("5 remaining", DayLandscapeEngine.formatPrayerProgressSummary(0, 0, 0))
        assertEquals("2 on time", DayLandscapeEngine.formatPrayerProgressSummary(2, 2, 0))
        assertEquals("2 on time · 1 late", DayLandscapeEngine.formatPrayerProgressSummary(3, 2, 1))
        assertEquals("1 late", DayLandscapeEngine.formatPrayerProgressSummary(1, 0, 1))
        assertEquals("All on time", DayLandscapeEngine.formatPrayerProgressSummary(5, 5, 0))

        assertEquals(
            "+12m",
            DayLandscapeEngine.formatElapsedSinceStart(
                "2026-12-20T05:00:00Z",
                "2026-12-20T05:12:00Z"
            )
        )
        assertEquals(
            "+1h 5m",
            DayLandscapeEngine.formatElapsedSinceStart(
                "2026-12-20T05:00:00Z",
                "2026-12-20T06:05:00Z"
            )
        )
        assertNull(
            DayLandscapeEngine.formatElapsedSinceStart(
                "2026-12-20T05:00:00Z",
                "2026-12-20T04:55:00Z"
            )
        )
    }

    @Test
    fun formatsClockIn24HourAnd12HourModes() {
        assertEquals("00:05", DayLandscapeEngine.formatClock(5.0, use24Hour = true))
        assertEquals("12:05 AM", DayLandscapeEngine.formatClock(5.0, use24Hour = false))
        assertEquals("12:30", DayLandscapeEngine.formatClock(750.0, use24Hour = true))
        assertEquals("12:30 PM", DayLandscapeEngine.formatClock(750.0, use24Hour = false))
        assertEquals("18:10", DayLandscapeEngine.formatClock(1090.0, use24Hour = true))
        assertEquals("6:10 PM", DayLandscapeEngine.formatClock(1090.0, use24Hour = false))
    }
}

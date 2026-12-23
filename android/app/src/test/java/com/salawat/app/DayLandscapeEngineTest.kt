package com.salawat.app

import com.salawat.app.data.PrayerLog
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.util.DayLandscapeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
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

    @Test
    fun resolvesActivePrayerBannerProgressSegmentsAndCountdownIn24hAnd12h() {
        val zone = ZoneId.of("Asia/Amman")
        val schedule = listOf(
            PrayerScheduleItem(
                prayer = PrayerName.FAJR,
                windowStart = "2026-12-20T05:14:00+03:00",
                windowEnd = "2026-12-20T06:34:00+03:00",
                log = null
            ),
            PrayerScheduleItem(
                prayer = PrayerName.DHUHR,
                windowStart = "2026-12-20T12:30:00+03:00",
                windowEnd = "2026-12-20T15:30:00+03:00",
                log = null
            ),
            PrayerScheduleItem(
                prayer = PrayerName.ASR,
                windowStart = "2026-12-20T15:30:00+03:00",
                windowEnd = "2026-12-20T18:00:00+03:00",
                log = null
            ),
            PrayerScheduleItem(
                prayer = PrayerName.MAGHRIB,
                windowStart = "2026-12-20T18:00:00+03:00",
                windowEnd = "2026-12-20T19:22:00+03:00",
                log = null
            ),
            PrayerScheduleItem(
                prayer = PrayerName.ISHA,
                windowStart = "2026-12-20T19:22:00+03:00",
                windowEnd = "2026-12-21T05:14:00+03:00",
                log = null
            )
        )

        // Midpoint of Fajr (05:14 to 06:34 -> 05:54 is 50%, 40m left)
        val fajrMid = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = Instant.parse("2026-12-20T05:54:00+03:00"),
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("Fajr", fajrMid.title)
        assertEquals("05:14 \u2013 06:34", fajrMid.periodText)
        assertEquals(0.5f, fajrMid.progress, 0.0001f)
        assertEquals(0, fajrMid.activeSegmentIndex)
        assertEquals("40m left", fajrMid.countdownText)
        assertFalse(fajrMid.countdownText!!.contains("Fajr"))
        assertSegmentProgresses(listOf(0.5f, 0f, 0f, 0f, 0f), fajrMid.segmentProgresses)

        // Exact start of Dhuhr -> progress 0f, Fajr segment 1f, Dhuhr segment active at 0f
        val atDhuhrStart = Instant.parse("2026-12-20T12:30:00+03:00")
        val dhuhrStartInfo = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = atDhuhrStart,
            zoneId = zone,
            use24Hour = true,
            isToday = true,
            selectedDate = LocalDate.of(2026, 12, 20)
        )
        assertEquals("Dhuhr", dhuhrStartInfo.title)
        assertEquals("12:30 \u2013 15:30", dhuhrStartInfo.periodText)
        assertEquals(0f, dhuhrStartInfo.progress, 0.0001f)
        assertEquals(PrayerName.DHUHR, dhuhrStartInfo.prayer)
        assertTrue(dhuhrStartInfo.isActive)
        assertEquals(1, dhuhrStartInfo.activeSegmentIndex)
        assertEquals("3h left", dhuhrStartInfo.countdownText)
        assertSegmentProgresses(listOf(1f, 0f, 0f, 0f, 0f), dhuhrStartInfo.segmentProgresses)

        // Midpoint of Asr (15:30 to 18:00 -> 16:45 is 50%, 1h 15m left)
        val atAsrMid = Instant.parse("2026-12-20T16:45:00+03:00")
        val asrMid24 = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = atAsrMid,
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("Asr", asrMid24.title)
        assertEquals("15:30 \u2013 18:00", asrMid24.periodText)
        assertEquals(0.5f, asrMid24.progress, 0.0001f)
        assertTrue(asrMid24.isActive)
        assertEquals(2, asrMid24.activeSegmentIndex)
        assertEquals("1h 15m left", asrMid24.countdownText)
        assertFalse(asrMid24.countdownText!!.contains("Asr"))
        assertSegmentProgresses(listOf(1f, 1f, 0.5f, 0f, 0f), asrMid24.segmentProgresses)

        // Sub-minute remaining in Maghrib (< 1m left)
        val maghribEndingSoon = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = Instant.parse("2026-12-20T19:21:30+03:00"),
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("Maghrib", maghribEndingSoon.title)
        assertEquals(3, maghribEndingSoon.activeSegmentIndex)
        assertEquals("< 1m left", maghribEndingSoon.countdownText)
        assertFalse(maghribEndingSoon.countdownText!!.contains("Maghrib"))

        // 12-hour period formatting on overnight Isha (19:22 to 05:14, 50% at 00:18 -> 4h 56m left)
        val duringIsha = Instant.parse("2026-12-21T00:18:00+03:00")
        val isha12 = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = duringIsha,
            zoneId = zone,
            use24Hour = false,
            isToday = true
        )
        assertEquals("Isha", isha12.title)
        assertEquals("7:22 PM \u2013 5:14 AM", isha12.periodText)
        assertEquals(0.5f, isha12.progress, 0.0001f)
        assertEquals(PrayerName.ISHA, isha12.prayer)
        assertTrue(isha12.isActive)
        assertEquals(4, isha12.activeSegmentIndex)
        assertEquals("4h 56m left", isha12.countdownText)
        assertFalse(isha12.countdownText!!.contains("Isha"))
        assertSegmentProgresses(listOf(1f, 1f, 1f, 1f, 0.5f), isha12.segmentProgresses)

        val isha24 = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = duringIsha,
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("19:22 \u2013 05:14", isha24.periodText)
    }

    @Test
    fun clampsWindowProgressAtBoundariesAndDegenerateWindows() {
        val start = Instant.parse("2026-12-20T12:00:00Z")
        val end = Instant.parse("2026-12-20T14:00:00Z")

        assertEquals(
            0f,
            DayLandscapeEngine.computeWindowProgress(start, end, Instant.parse("2026-12-20T11:30:00Z")),
            0.0001f
        )
        assertEquals(
            0f,
            DayLandscapeEngine.computeWindowProgress(start, end, start),
            0.0001f
        )
        assertEquals(
            0.25f,
            DayLandscapeEngine.computeWindowProgress(start, end, Instant.parse("2026-12-20T12:30:00Z")),
            0.0001f
        )
        assertEquals(
            1f,
            DayLandscapeEngine.computeWindowProgress(start, end, end),
            0.0001f
        )
        assertEquals(
            1f,
            DayLandscapeEngine.computeWindowProgress(start, end, Instant.parse("2026-12-20T15:00:00Z")),
            0.0001f
        )
        // Degenerate zero-duration window never divides by zero
        assertEquals(
            0f,
            DayLandscapeEngine.computeWindowProgress(start, start, start.minusSeconds(1)),
            0.0001f
        )
        assertEquals(
            1f,
            DayLandscapeEngine.computeWindowProgress(start, start, start),
            0.0001f
        )
    }

    @Test
    fun resolvesBetweenPrayerGapsDayCompleteAndLoadingFallbacks() {
        val zone = ZoneId.of("Asia/Amman")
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

        // Pre-Fajr on Today (all 5 segments empty, countdown omits prayer name)
        val preFajr = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = Instant.parse("2026-12-20T03:00:00+03:00"),
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("Next: Fajr", preFajr.title)
        assertEquals("05:00 \u2013 06:30", preFajr.periodText)
        assertEquals(0f, preFajr.progress, 0.0001f)
        assertEquals(PrayerName.FAJR, preFajr.prayer)
        assertFalse(preFajr.isActive)
        assertNull(preFajr.activeSegmentIndex)
        assertEquals("in 2h", preFajr.countdownText)
        assertFalse(preFajr.countdownText!!.contains("Fajr"))
        assertSegmentProgresses(listOf(0f, 0f, 0f, 0f, 0f), preFajr.segmentProgresses)

        // Sub-minute before Fajr -> "in < 1m"
        val preFajrSoon = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = Instant.parse("2026-12-20T04:59:30+03:00"),
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("in < 1m", preFajrSoon.countdownText)

        // Post-Sunrise / before Dhuhr gap (Fajr segment 1f, remaining 4 empty)
        val sunriseGap = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = Instant.parse("2026-12-20T09:15:00+03:00"),
            zoneId = zone,
            use24Hour = false,
            isToday = true
        )
        assertEquals("Next: Dhuhr", sunriseGap.title)
        assertEquals("12:30 PM \u2013 3:30 PM", sunriseGap.periodText)
        assertEquals(0f, sunriseGap.progress, 0.0001f)
        assertEquals(PrayerName.DHUHR, sunriseGap.prayer)
        assertFalse(sunriseGap.isActive)
        assertNull(sunriseGap.activeSegmentIndex)
        assertEquals("in 3h 15m", sunriseGap.countdownText)
        assertFalse(sunriseGap.countdownText!!.contains("Dhuhr"))
        assertSegmentProgresses(listOf(1f, 0f, 0f, 0f, 0f), sunriseGap.segmentProgresses)

        // After all windows ended on Today -> Day Complete, all 5 segments 1f, no countdown
        val afterIsha = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = schedule,
            now = Instant.parse("2026-12-20T23:59:30+03:00"),
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("Day Complete", afterIsha.title)
        assertNull(afterIsha.periodText)
        assertEquals(1f, afterIsha.progress, 0.0001f)
        assertNull(afterIsha.prayer)
        assertFalse(afterIsha.isActive)
        assertNull(afterIsha.activeSegmentIndex)
        assertNull(afterIsha.countdownText)
        assertSegmentProgresses(listOf(1f, 1f, 1f, 1f, 1f), afterIsha.segmentProgresses)

        // Null / empty prayers (loading) -> all 5 segments 0f, no countdown
        val loading = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = null,
            now = Instant.parse("2026-12-20T16:00:00+03:00"),
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("Prayer Schedule", loading.title)
        assertNull(loading.periodText)
        assertEquals(0f, loading.progress, 0.0001f)
        assertFalse(loading.isActive)
        assertNull(loading.activeSegmentIndex)
        assertNull(loading.countdownText)
        assertSegmentProgresses(listOf(0f, 0f, 0f, 0f, 0f), loading.segmentProgresses)
    }

    @Test
    fun resolvesNonTodayPastAndFutureDatesWithoutLiveProgress() {
        val zone = ZoneId.of("Asia/Amman")
        val now = Instant.parse("2026-12-20T16:15:00+03:00")

        val pastDate = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = null,
            now = now,
            zoneId = zone,
            use24Hour = true,
            isToday = false,
            selectedDate = LocalDate.of(2026, 12, 19)
        )
        assertEquals("Past Schedule", pastDate.title)
        assertEquals("Sat, Dec 19", pastDate.periodText)
        assertEquals(1f, pastDate.progress, 0.0001f)
        assertFalse(pastDate.isActive)
        assertNull(pastDate.activeSegmentIndex)
        assertNull(pastDate.countdownText)
        assertSegmentProgresses(listOf(1f, 1f, 1f, 1f, 1f), pastDate.segmentProgresses)

        val futureDate = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = null,
            now = now,
            zoneId = zone,
            use24Hour = true,
            isToday = false,
            selectedDate = LocalDate.of(2026, 12, 22)
        )
        assertEquals("Upcoming Schedule", futureDate.title)
        assertEquals("Tue, Dec 22", futureDate.periodText)
        assertEquals(0f, futureDate.progress, 0.0001f)
        assertFalse(futureDate.isActive)
        assertNull(futureDate.activeSegmentIndex)
        assertNull(futureDate.countdownText)
        assertSegmentProgresses(listOf(0f, 0f, 0f, 0f, 0f), futureDate.segmentProgresses)

        // Fallback when selectedDate is omitted but prayers are provided
        val pastSchedule = makeSchedule(
            offset = "+03:00",
            times = mapOf(
                PrayerName.FAJR to ("05:00" to "06:30"),
                PrayerName.DHUHR to ("12:30" to "15:30"),
                PrayerName.ASR to ("15:30" to "18:00"),
                PrayerName.MAGHRIB to ("18:00" to "19:20"),
                PrayerName.ISHA to ("19:20" to "23:59")
            )
        )
        val pastFallback = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = pastSchedule,
            now = Instant.parse("2026-12-22T10:00:00+03:00"),
            zoneId = zone,
            isToday = false,
            selectedDate = null
        )
        assertEquals("Past Schedule", pastFallback.title)
        assertNull(pastFallback.periodText)
        assertEquals(1f, pastFallback.progress, 0.0001f)
        assertNull(pastFallback.activeSegmentIndex)
        assertNull(pastFallback.countdownText)
        assertSegmentProgresses(listOf(1f, 1f, 1f, 1f, 1f), pastFallback.segmentProgresses)
    }

    @Test
    fun hidesCountdownAndClearsLoggableActivePrayerOnceLogged() {
        val zone = ZoneId.of("Asia/Amman")
        val asrStart = "2026-12-20T15:30:00+03:00"
        val asrEnd = "2026-12-20T18:00:00+03:00"
        val unloggedSchedule = makeSchedule(
            offset = "+03:00",
            times = mapOf(
                PrayerName.FAJR to ("05:00" to "06:30"),
                PrayerName.DHUHR to ("12:30" to "15:30"),
                PrayerName.ASR to ("15:30" to "18:00"),
                PrayerName.MAGHRIB to ("18:00" to "19:20"),
                PrayerName.ISHA to ("19:20" to "23:59")
            )
        )
        val atAsrMid = Instant.parse("2026-12-20T16:45:00+03:00")

        // Unlogged active prayer shows countdown & exposes loggableActivePrayer
        val unloggedInfo = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = unloggedSchedule,
            now = atAsrMid,
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("Asr", unloggedInfo.title)
        assertEquals("15:30 \u2013 18:00", unloggedInfo.periodText)
        assertEquals("1h 15m left", unloggedInfo.countdownText)
        assertEquals(PrayerName.ASR, unloggedInfo.activePrayer)
        assertFalse(unloggedInfo.isActivePrayerLogged)
        assertEquals(PrayerName.ASR, unloggedInfo.loggableActivePrayer)
        assertSegmentProgresses(listOf(1f, 1f, 0.5f, 0f, 0f), unloggedInfo.segmentProgresses)

        // Logged active prayer hides countdown & clears loggableActivePrayer while keeping title/period/segments
        val loggedAsrSchedule = unloggedSchedule.map { item ->
            if (item.prayer == PrayerName.ASR) {
                item.copy(
                    log = PrayerLog(
                        id = "log-asr",
                        userId = "u1",
                        prayerDate = "2026-12-20",
                        prayer = PrayerName.ASR,
                        prayedAt = "2026-12-20T16:00:00+03:00",
                        loggedAt = "2026-12-20T16:00:00+03:00",
                        windowStart = asrStart,
                        windowEnd = asrEnd,
                        isLate = false
                    )
                )
            } else {
                item
            }
        }
        val loggedInfo = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = loggedAsrSchedule,
            now = atAsrMid,
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("Asr", loggedInfo.title)
        assertEquals("15:30 \u2013 18:00", loggedInfo.periodText)
        assertNull(loggedInfo.countdownText)
        assertEquals(0.5f, loggedInfo.progress, 0.0001f)
        assertEquals(2, loggedInfo.activeSegmentIndex)
        assertEquals(PrayerName.ASR, loggedInfo.activePrayer)
        assertTrue(loggedInfo.isActivePrayerLogged)
        assertNull(loggedInfo.loggableActivePrayer)
        assertSegmentProgresses(listOf(1f, 1f, 0.5f, 0f, 0f), loggedInfo.segmentProgresses)

        // Defensive: between-prayers upcoming prayer already marked logged hides countdown
        val loggedUpcomingSchedule = unloggedSchedule.map { item ->
            if (item.prayer == PrayerName.DHUHR) {
                item.copy(
                    log = PrayerLog(
                        id = "log-dhuhr",
                        userId = "u1",
                        prayerDate = "2026-12-20",
                        prayer = PrayerName.DHUHR,
                        prayedAt = "2026-12-20T12:30:00+03:00",
                        loggedAt = "2026-12-20T12:30:00+03:00",
                        windowStart = item.windowStart,
                        windowEnd = item.windowEnd,
                        isLate = false
                    )
                )
            } else {
                item
            }
        }
        val upcomingLogged = DayLandscapeEngine.resolveCurrentPrayerBannerInfo(
            prayers = loggedUpcomingSchedule,
            now = Instant.parse("2026-12-20T10:00:00+03:00"),
            zoneId = zone,
            use24Hour = true,
            isToday = true
        )
        assertEquals("Next: Dhuhr", upcomingLogged.title)
        assertEquals("12:30 \u2013 15:30", upcomingLogged.periodText)
        assertNull(upcomingLogged.countdownText)
        assertNull(upcomingLogged.activePrayer)
        assertNull(upcomingLogged.loggableActivePrayer)
    }

    @Test
    fun detectsFuturePrayersByWindowStartBoundary() {
        val dhuhrStart = "2026-12-23T12:30:00+03:00"

        // Strictly before start -> future
        assertTrue(
            DayLandscapeEngine.isFuturePrayer(
                dhuhrStart,
                Instant.parse("2026-12-23T10:17:00+03:00")
            )
        )
        assertTrue(
            DayLandscapeEngine.isFuturePrayer(
                dhuhrStart,
                Instant.parse("2026-12-23T12:29:59+03:00")
            )
        )

        // Exact start boundary -> loggable (not future)
        assertFalse(
            DayLandscapeEngine.isFuturePrayer(
                dhuhrStart,
                Instant.parse("2026-12-23T12:30:00+03:00")
            )
        )

        // Active window -> not future
        assertFalse(
            DayLandscapeEngine.isFuturePrayer(
                dhuhrStart,
                Instant.parse("2026-12-23T13:45:00+03:00")
            )
        )

        // After window -> not future
        assertFalse(
            DayLandscapeEngine.isFuturePrayer(
                dhuhrStart,
                Instant.parse("2026-12-23T16:00:00+03:00")
            )
        )

        // Future date -> future
        assertTrue(
            DayLandscapeEngine.isFuturePrayer(
                "2026-12-24T05:15:00+03:00",
                Instant.parse("2026-12-23T22:00:00+03:00")
            )
        )

        // Past date -> not future
        assertFalse(
            DayLandscapeEngine.isFuturePrayer(
                "2026-12-22T19:20:00+03:00",
                Instant.parse("2026-12-23T10:17:00+03:00")
            )
        )

        // Malformed / blank ISO string -> safe false
        assertFalse(DayLandscapeEngine.isFuturePrayer("not-a-timestamp", Instant.parse("2026-12-23T10:17:00+03:00")))
        assertFalse(DayLandscapeEngine.isFuturePrayer("", Instant.parse("2026-12-23T10:17:00+03:00")))
    }

    private fun assertSegmentProgresses(expected: List<Float>, actual: List<Float>) {
        assertEquals(5, actual.size)
        expected.forEachIndexed { idx, value ->
            assertEquals("Segment $idx mismatch", value, actual[idx], 0.0001f)
        }
    }
}

package com.salawat.app

import com.salawat.app.data.DailySchedule
import com.salawat.app.data.PrayerLog
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.widget.DayLandscapeBitmapRenderer
import com.salawat.app.widget.DayLandscapeWidgetStateResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory

class DayLandscapeWidgetTest {

    private fun makeUpcoming(
        date: String = "2026-12-20",
        timezone: String = "Asia/Amman",
        offset: String = "+03:00",
        loggedPrayers: Map<PrayerName, Boolean> = emptyMap() // prayer -> isLate
    ): UpcomingSchedule {
        val windows = mapOf(
            PrayerName.FAJR to ("05:00" to "06:30"),
            PrayerName.DHUHR to ("12:30" to "15:30"),
            PrayerName.ASR to ("15:30" to "18:00"),
            PrayerName.MAGHRIB to ("18:00" to "19:20"),
            PrayerName.ISHA to ("19:20" to "23:59")
        )
        val prayers = PrayerName.entries.map { prayer ->
            val (start, end) = windows.getValue(prayer)
            val startIso = "${date}T$start:00$offset"
            val endIso = "${date}T$end:00$offset"
            val isLate = loggedPrayers[prayer]
            val log = isLate?.let { late ->
                PrayerLog(
                    id = "log-${prayer.apiKey}",
                    userId = "u1",
                    prayerDate = date,
                    prayer = prayer,
                    prayedAt = startIso,
                    loggedAt = startIso,
                    windowStart = startIso,
                    windowEnd = endIso,
                    isLate = late
                )
            }
            PrayerScheduleItem(
                prayer = prayer,
                windowStart = startIso,
                windowEnd = endIso,
                log = log
            )
        }
        return UpcomingSchedule(
            locationConfigured = true,
            timezone = timezone,
            days = listOf(
                DailySchedule(
                    locationConfigured = true,
                    date = date,
                    timezone = timezone,
                    location = null,
                    prayers = prayers
                )
            )
        )
    }

    @Test
    fun signedOutWidgetStillRendersLiveSkyWithSignInPromptAndNoQuickLog() {
        val nowMs = Instant.parse("2026-12-20T18:10:00+03:00").toEpochMilli()
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = null,
            nowMillis = nowMs,
            isSignedIn = false,
            fallbackZoneId = ZoneId.of("Asia/Amman")
        )

        assertEquals("Tap to sign in to Salawat", model.emptyMessage)
        assertFalse(model.needsNetworkRefresh)
        assertNull(model.loggableActivePrayer)
        assertNull(model.scheduleDate)
        assertEquals("Maghrib Dusk", model.frame.phaseLabel)
        assertTrue(model.nextRefreshAtMillis > nowMs)
    }

    @Test
    fun missingCacheRequestsNetworkSyncWhileShowingLiveSky() {
        val nowMs = Instant.parse("2026-12-20T12:30:00+03:00").toEpochMilli()
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = null,
            nowMillis = nowMs,
            isSignedIn = true,
            fallbackZoneId = ZoneId.of("Asia/Amman")
        )

        assertNotNull(model.emptyMessage)
        assertTrue(model.needsNetworkRefresh)
        assertNull(model.loggableActivePrayer)
        assertEquals("Dhuhr", model.frame.phaseLabel)
    }

    @Test
    fun unconfiguredLocationPromptsUserWithoutPollingNetwork() {
        val nowMs = Instant.parse("2026-12-20T12:30:00+03:00").toEpochMilli()
        val unconfigured = UpcomingSchedule(
            locationConfigured = false,
            timezone = null,
            days = emptyList()
        )
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = unconfigured,
            nowMillis = nowMs,
            isSignedIn = true,
            fallbackZoneId = ZoneId.of("Asia/Amman")
        )

        assertEquals("Tap to set your prayer location", model.emptyMessage)
        assertFalse(model.needsNetworkRefresh)
        assertNull(model.loggableActivePrayer)
        assertEquals("Dhuhr", model.frame.phaseLabel)
    }

    @Test
    fun resolvesUnloggedActivePrayerWithQuickLogButtonSegmentsAnd12h24hPeriod() {
        val upcoming = makeUpcoming(
            loggedPrayers = mapOf(
                PrayerName.FAJR to false,
                PrayerName.DHUHR to false
            )
        )
        val nowMs = Instant.parse("2026-12-20T16:45:00+03:00").toEpochMilli()
        val model24 = DayLandscapeWidgetStateResolver.resolve(
            upcoming = upcoming,
            nowMillis = nowMs,
            isSignedIn = true,
            use24Hour = true
        )

        assertNull(model24.emptyMessage)
        assertNull(model24.staleMessage)
        assertFalse(model24.needsNetworkRefresh)
        assertEquals("2026-12-20", model24.scheduleDate)
        assertEquals(2, model24.completedCount)
        assertEquals("Asr", model24.bannerInfo.title)
        assertEquals("15:30 \u2013 18:00", model24.bannerInfo.periodText)
        assertEquals("1h 15m left", model24.bannerInfo.countdownText)
        assertFalse(model24.bannerInfo.countdownText!!.contains("Asr"))
        assertEquals(2, model24.bannerInfo.activeSegmentIndex)
        assertSegmentProgresses(listOf(1f, 1f, 0.5f, 0f, 0f), model24.bannerInfo.segmentProgresses)
        assertFalse(model24.bannerInfo.isActivePrayerLogged)
        assertEquals(PrayerName.ASR, model24.loggableActivePrayer)
        assertEquals("Asr Golden", model24.frame.phaseLabel)

        val model12 = DayLandscapeWidgetStateResolver.resolve(
            upcoming = upcoming,
            nowMillis = nowMs,
            isSignedIn = true,
            use24Hour = false
        )
        assertEquals("3:30 PM \u2013 6:00 PM", model12.bannerInfo.periodText)
        assertEquals("1h 15m left", model12.bannerInfo.countdownText)
        assertEquals(PrayerName.ASR, model12.loggableActivePrayer)
    }

    @Test
    fun hidesQuickLogButtonAndCountdownOnceActivePrayerIsLogged() {
        val upcoming = makeUpcoming(
            loggedPrayers = mapOf(
                PrayerName.FAJR to false,
                PrayerName.DHUHR to false,
                PrayerName.ASR to false
            )
        )
        val nowMs = Instant.parse("2026-12-20T16:45:00+03:00").toEpochMilli()
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = upcoming,
            nowMillis = nowMs,
            isSignedIn = true,
            use24Hour = true
        )

        assertNull(model.emptyMessage)
        assertEquals(3, model.completedCount)
        assertEquals("Asr", model.bannerInfo.title)
        assertEquals("15:30 \u2013 18:00", model.bannerInfo.periodText)
        assertNull(model.bannerInfo.countdownText)
        assertTrue(model.bannerInfo.isActivePrayerLogged)
        assertNull(model.loggableActivePrayer)
        assertEquals(2, model.bannerInfo.activeSegmentIndex)
        assertSegmentProgresses(listOf(1f, 1f, 0.5f, 0f, 0f), model.bannerInfo.segmentProgresses)
    }

    @Test
    fun hidesQuickLogButtonBetweenPrayersDayCompleteAndStaleCache() {
        val upcoming = makeUpcoming()

        // Between Sunrise & Dhuhr
        val gapMs = Instant.parse("2026-12-20T09:15:00+03:00").toEpochMilli()
        val gapModel = DayLandscapeWidgetStateResolver.resolve(upcoming, gapMs, isSignedIn = true)
        assertEquals("Next: Dhuhr", gapModel.bannerInfo.title)
        assertEquals("12:30 \u2013 15:30", gapModel.bannerInfo.periodText)
        assertEquals("in 3h 15m", gapModel.bannerInfo.countdownText)
        assertNull(gapModel.loggableActivePrayer)
        assertSegmentProgresses(listOf(1f, 0f, 0f, 0f, 0f), gapModel.bannerInfo.segmentProgresses)

        // Day Complete (after Isha ends)
        val afterIshaMs = Instant.parse("2026-12-20T23:59:30+03:00").toEpochMilli()
        val doneModel = DayLandscapeWidgetStateResolver.resolve(upcoming, afterIshaMs, isSignedIn = true)
        assertEquals("Day Complete", doneModel.bannerInfo.title)
        assertNull(doneModel.bannerInfo.countdownText)
        assertNull(doneModel.loggableActivePrayer)
        assertSegmentProgresses(listOf(1f, 1f, 1f, 1f, 1f), doneModel.bannerInfo.segmentProgresses)

        // Stale cache (cache only has 2026-12-20, now is 2026-12-21)
        val staleMs = Instant.parse("2026-12-21T16:00:00+03:00").toEpochMilli()
        val staleModel = DayLandscapeWidgetStateResolver.resolve(upcoming, staleMs, isSignedIn = true)
        assertEquals("Tap to sync today", staleModel.staleMessage)
        assertTrue(staleModel.needsNetworkRefresh)
        assertNull(staleModel.scheduleDate)
        assertNull(staleModel.loggableActivePrayer)
        assertEquals("Past Schedule", staleModel.bannerInfo.title)
    }

    @Test
    fun applyLoggedPrayerPatchesCachedUpcomingScheduleAndUpdatesWidgetModel() {
        val upcoming = makeUpcoming(
            loggedPrayers = mapOf(PrayerName.FAJR to false)
        )
        val nowMs = Instant.parse("2026-12-20T16:45:00+03:00").toEpochMilli()
        val before = DayLandscapeWidgetStateResolver.resolve(upcoming, nowMs, isSignedIn = true)
        assertEquals(1, before.completedCount)
        assertEquals(PrayerName.ASR, before.loggableActivePrayer)
        assertEquals("1h 15m left", before.bannerInfo.countdownText)

        val newLog = PrayerLog(
            id = "log-asr-now",
            userId = "u1",
            prayerDate = "2026-12-20",
            prayer = PrayerName.ASR,
            prayedAt = "2026-12-20T16:45:00+03:00",
            loggedAt = "2026-12-20T16:45:00+03:00",
            windowStart = "2026-12-20T15:30:00+03:00",
            windowEnd = "2026-12-20T18:00:00+03:00",
            isLate = false
        )
        val patched = DayLandscapeWidgetStateResolver.applyLoggedPrayer(
            upcoming = upcoming,
            prayerDate = "2026-12-20",
            log = newLog
        )
        val after = DayLandscapeWidgetStateResolver.resolve(patched, nowMs, isSignedIn = true)
        assertEquals(2, after.completedCount)
        assertNull(after.loggableActivePrayer)
        assertNull(after.bannerInfo.countdownText)
        assertTrue(after.bannerInfo.isActivePrayerLogged)
        assertEquals("Asr", after.bannerInfo.title)
        assertEquals("15:30 \u2013 18:00", after.bannerInfo.periodText)
    }

    @Test
    fun schedulesNextRefreshAtEarlierOfQuarterHourOrPrayerTransition() {
        val upcoming = makeUpcoming()

        // 16:04 -> next quarter-hour is 16:15 (earlier than Maghrib 18:00)
        val at1604 = Instant.parse("2026-12-20T16:04:00+03:00").toEpochMilli()
        val m1 = DayLandscapeWidgetStateResolver.resolve(upcoming, at1604, isSignedIn = true)
        assertEquals(
            Instant.parse("2026-12-20T16:15:00+03:00").toEpochMilli(),
            m1.nextRefreshAtMillis
        )

        // 19:16 -> Isha at 19:20 is earlier than 19:30 quarter-hour
        val at1916 = Instant.parse("2026-12-20T19:16:00+03:00").toEpochMilli()
        val m2 = DayLandscapeWidgetStateResolver.resolve(upcoming, at1916, isSignedIn = true)
        assertEquals(
            Instant.parse("2026-12-20T19:20:00+03:00").toEpochMilli(),
            m2.nextRefreshAtMillis
        )
    }

    @Test
    fun capsBitmapAndSegmentBarDimensionsSafelyForRemoteViewsBinderLimit() {
        val (w, h) = DayLandscapeBitmapRenderer.computeBitmapDimensions(
            widthDp = 420,
            heightDp = 220,
            density = 3.5f
        )
        assertTrue(w <= 480)
        assertTrue(h <= 256)
        assertTrue(w >= 180)
        assertTrue(h >= 90)
        assertTrue("Bitmap must stay well below 1MB Binder limit", w * h * 4 <= 512_000)

        val segDims = DayLandscapeBitmapRenderer.computeSegmentBarDimensions(
            widthDp = 420,
            density = 3.5f
        )
        assertTrue(segDims.widthPx <= 480)
        assertTrue(segDims.widthPx >= 150)
        assertTrue(segDims.heightPx in 8..24)
        assertTrue(segDims.segmentWidthPx > 0f)
        assertTrue(
            "Combined background + segment bar bitmaps must stay well below 1MB Binder limit",
            (w * h + segDims.widthPx * segDims.heightPx) * 4 <= 600_000
        )
    }

    @Test
    fun pureSpectatorShowsCalmPromptWithoutNetworkPollingOrQuickLogEvenWithCachedSchedule() {
        val upcoming = makeUpcoming(loggedPrayers = mapOf(PrayerName.FAJR to false))
        val nowMs = Instant.parse("2026-12-20T16:45:00+03:00").toEpochMilli()
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = upcoming,
            nowMillis = nowMs,
            isSignedIn = true,
            fallbackZoneId = ZoneId.of("Asia/Amman"),
            use24Hour = true,
            isPureSpectator = true
        )

        assertEquals("Spectator mode \u2014 tap to view your group", model.emptyMessage)
        assertFalse(model.needsNetworkRefresh)
        assertNull(model.loggableActivePrayer)
        assertNull(model.scheduleDate)
        assertEquals(0, model.completedCount)
        assertTrue(model.nextRefreshAtMillis > nowMs)
    }

    @Test
    fun widgetLayoutsContainOnlyRemoteViewsSafeTags() {
        val allowedTags = setOf(
            "FrameLayout",
            "LinearLayout",
            "RelativeLayout",
            "GridLayout",
            "ImageView",
            "TextView",
            "Button",
            "ImageButton",
            "ProgressBar",
            "Chronometer",
            "AnalogClock",
            "TextClock"
        )
        val layoutFiles = listOf(
            File("src/main/res/layout/widget_day_landscape.xml"),
            File("src/main/res/layout/widget_day_landscape_preview.xml")
        )
        val factory = DocumentBuilderFactory.newInstance()
        for (file in layoutFiles) {
            assertTrue("Expected layout file to exist: ${file.path}", file.exists())
            val doc = factory.newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("*")
            for (i in 0 until nodes.length) {
                val tag = nodes.item(i).nodeName
                assertTrue(
                    "Tag <$tag> in ${file.name} is not a @RemoteView widget class",
                    tag in allowedTags
                )
            }
        }
    }

    private fun assertSegmentProgresses(expected: List<Float>, actual: List<Float>) {
        assertEquals(5, actual.size)
        expected.forEachIndexed { idx, value ->
            assertEquals("Segment $idx mismatch", value, actual[idx], 0.0001f)
        }
    }
}

package com.salawat.app

import com.salawat.app.data.ApiException
import com.salawat.app.data.DailySchedule
import com.salawat.app.data.PrayerLog
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.widget.BackgroundWorkCoordinator
import com.salawat.app.widget.DayLandscapeBitmapRenderer
import com.salawat.app.widget.DayLandscapeWidgetStateResolver
import com.salawat.app.widget.executeWithBackgroundRetry
import com.salawat.app.widget.formatWidgetLogErrorMessage
import com.salawat.app.widget.isRetryableBackgroundFailure
import com.salawat.app.widget.resolveBackgroundPrayedAtIso
import com.salawat.app.widget.shouldRescheduleRemindersAfterBackgroundWork
import com.salawat.app.widget.shouldSkipBackgroundWork
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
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

    @Test
    fun widgetCheckButtonMatchesM3TonalSquircleSpecAndPlacement() {
        val factory = DocumentBuilderFactory.newInstance()

        // 1. Live widget layout: 66dp shadow-padded canvas (54dp squircle), top|end clear above minaret
        val liveDoc = factory.newDocumentBuilder().parse(File("src/main/res/layout/widget_day_landscape.xml"))
        val liveImages = liveDoc.getElementsByTagName("ImageView")
        var foundCheckBtn = false
        for (i in 0 until liveImages.length) {
            val attrs = liveImages.item(i).attributes
            if (attrs.getNamedItem("android:id")?.nodeValue == "@+id/landscape_log_check_btn") {
                foundCheckBtn = true
                assertEquals("66dp", attrs.getNamedItem("android:layout_width")?.nodeValue)
                assertEquals("66dp", attrs.getNamedItem("android:layout_height")?.nodeValue)
                assertEquals("top|end", attrs.getNamedItem("android:layout_gravity")?.nodeValue)
            }
        }
        assertTrue("Expected landscape_log_check_btn in widget_day_landscape.xml", foundCheckBtn)

        // 2. Preview widget layout: matching 66dp top|end M3 Tonal Squircle button
        val previewDoc = factory.newDocumentBuilder().parse(File("src/main/res/layout/widget_day_landscape_preview.xml"))
        val previewImages = previewDoc.getElementsByTagName("ImageView")
        var foundPreviewBtn = false
        for (i in 0 until previewImages.length) {
            val attrs = previewImages.item(i).attributes
            if (attrs.getNamedItem("android:src")?.nodeValue == "@drawable/widget_landscape_check_btn_idle") {
                foundPreviewBtn = true
                assertEquals("66dp", attrs.getNamedItem("android:layout_width")?.nodeValue)
                assertEquals("66dp", attrs.getNamedItem("android:layout_height")?.nodeValue)
                assertEquals("top|end", attrs.getNamedItem("android:layout_gravity")?.nodeValue)
            }
        }
        assertTrue("Expected M3 tonal squircle check button in widget_day_landscape_preview.xml", foundPreviewBtn)

        // 3. Idle & confirmed drawables: 66dp shadow-padded squircle vectors with M3 tonal colors
        val expectedSpecs = mapOf(
            "src/main/res/drawable/widget_landscape_check_btn_idle.xml" to ("#FFA6F2DC" to "#FF00382D"),
            "src/main/res/drawable/widget_landscape_check_btn_confirmed.xml" to ("#FF0F8C78" to "#FFFFFFFF")
        )
        for ((path, expectedColors) in expectedSpecs) {
            val (expectedFill, expectedCheckStroke) = expectedColors
            val doc = factory.newDocumentBuilder().parse(File(path))
            val rootAttrs = doc.documentElement.attributes
            assertEquals("66dp", rootAttrs.getNamedItem("android:width")?.nodeValue)
            assertEquals("66dp", rootAttrs.getNamedItem("android:height")?.nodeValue)
            assertEquals("66", rootAttrs.getNamedItem("android:viewportWidth")?.nodeValue)
            assertEquals("66", rootAttrs.getNamedItem("android:viewportHeight")?.nodeValue)

            val paths = doc.getElementsByTagName("path")
            assertEquals(3, paths.length)
            assertEquals(expectedFill, paths.item(1).attributes.getNamedItem("android:fillColor")?.nodeValue)
            assertEquals(expectedCheckStroke, paths.item(2).attributes.getNamedItem("android:strokeColor")?.nodeValue)
        }

        // 4. Countdown pill stroke softened to #26FFFFFF
        val pillDoc = factory.newDocumentBuilder().parse(File("src/main/res/drawable/widget_landscape_pill_bg.xml"))
        val strokes = pillDoc.getElementsByTagName("stroke")
        assertEquals(1, strokes.length)
        assertEquals("#26FFFFFF", strokes.item(0).attributes.getNamedItem("android:color")?.nodeValue)

        // 5. Bitmap button dimensions stay crisp and well under RemoteViews 1MB Binder budget
        val (w1, h1) = DayLandscapeBitmapRenderer.computeQuickLogButtonDimensions(density = 1f)
        assertEquals(66, w1)
        assertEquals(66, h1)

        val (w3, h3) = DayLandscapeBitmapRenderer.computeQuickLogButtonDimensions(density = 3.5f)
        assertEquals(198, w3)
        assertEquals(198, h3)

        val (bgW, bgH) = DayLandscapeBitmapRenderer.computeBitmapDimensions(420, 220, 3.5f)
        val segDims = DayLandscapeBitmapRenderer.computeSegmentBarDimensions(420, 3.5f)
        val totalBitmapBytes = (bgW * bgH + segDims.widthPx * segDims.heightPx + w3 * h3) * 4
        assertTrue(
            "Combined background + segment bar + squircle button bitmaps must stay well below 1MB Binder limit",
            totalBitmapBytes <= 750_000
        )
    }

    @Test
    fun backgroundRetryRecoversFromTransientDnsAnd503ButNeverRetries4xx() = runBlocking {
        // 1. Transient UnknownHostException + 503 refresh error recover on 3rd attempt
        val attempts = AtomicInteger(0)
        val recordedDelays = mutableListOf<Long>()
        val result = executeWithBackgroundRetry(
            maxAttempts = 3,
            delaysMs = listOf(350L, 800L),
            delayFn = { recordedDelays.add(it) }
        ) {
            when (attempts.incrementAndGet()) {
                1 -> throw UnknownHostException("Unable to resolve host")
                2 -> throw ApiException(503, "Transient refresh error")
                else -> "logged"
            }
        }
        assertEquals("logged", result)
        assertEquals(3, attempts.get())
        assertEquals(listOf(350L, 800L), recordedDelays)

        // 2. Non-retryable 400 and 401 ApiExceptions fail fast on attempt 1
        assertFalse(isRetryableBackgroundFailure(ApiException(400, "Before window")))
        assertFalse(isRetryableBackgroundFailure(ApiException(401, "Expired")))
        assertTrue(isRetryableBackgroundFailure(ApiException(503, "Upstream unavailable")))
        assertTrue(isRetryableBackgroundFailure(IOException("Socket reset")))

        val authAttempts = AtomicInteger(0)
        var caught401: ApiException? = null
        try {
            executeWithBackgroundRetry(maxAttempts = 3, delayFn = {}) {
                authAttempts.incrementAndGet()
                throw ApiException(401, "Session expired")
            }
        } catch (e: ApiException) {
            caught401 = e
        }
        assertNotNull(caught401)
        assertEquals(401, caught401.statusCode)
        assertEquals(1, authAttempts.get())

        // 3. Exhausting maxAttempts rethrows the last transient IOException
        val exhaustAttempts = AtomicInteger(0)
        var caughtIo: IOException? = null
        try {
            executeWithBackgroundRetry(maxAttempts = 3, delayFn = {}) {
                exhaustAttempts.incrementAndGet()
                throw UnknownHostException("Still offline")
            }
        } catch (e: IOException) {
            caughtIo = e
        }
        assertNotNull(caughtIo)
        assertEquals(3, exhaustAttempts.get())
    }

    @Test
    fun resolvesBackgroundPrayedAtIsoAndFormatsFriendlyWidgetErrors() {
        val tapMs = Instant.parse("2026-12-24T12:30:00Z").toEpochMilli()

        // Prompt execution (< 15s) defers to server Utc::now() (null)
        assertNull(resolveBackgroundPrayedAtIso(tapMs, tapMs + 4_000L))
        assertNull(resolveBackgroundPrayedAtIso(tapMs, tapMs + 15_000L))
        assertNull(resolveBackgroundPrayedAtIso(0L, tapMs + 60_000L))

        // Deferred offline execution (> 15s) preserves exact tap instant
        assertEquals(
            "2026-12-24T12:30:00Z",
            resolveBackgroundPrayedAtIso(tapMs, tapMs + 90_000L)
        )

        // User-friendly error messages
        assertEquals(
            "Session expired. Open Salawat to sign in again.",
            formatWidgetLogErrorMessage("Asr", ApiException(401, "Invalid session"))
        )
        assertEquals(
            "Prayer cannot be logged before its start time",
            formatWidgetLogErrorMessage("Asr", ApiException(400, "Prayer cannot be logged before its start time"))
        )
        assertEquals(
            "Couldn't connect to server. Please check your connection and try again.",
            formatWidgetLogErrorMessage("Asr", UnknownHostException("Unable to resolve host \"hudhud.znajjar.dev\""))
        )
        assertEquals(
            "Couldn't connect to server. Please check your connection and try again.",
            formatWidgetLogErrorMessage("Asr", ApiException(503, "Network error while refreshing session"))
        )
    }

    @Test
    fun pureSpectatorAndSignedOutSuppressBackgroundWorkersAndReminderRescheduling() {
        // Pure spectator skips background WorkManager schedule sync & quick-log even with a valid token
        assertTrue(shouldSkipBackgroundWork(isPureSpectator = true, authToken = "valid-token"))
        assertTrue(shouldSkipBackgroundWork(isPureSpectator = true, authToken = null))

        // Signed-out / blank token always skips background workers
        assertTrue(shouldSkipBackgroundWork(isPureSpectator = false, authToken = null))
        assertTrue(shouldSkipBackgroundWork(isPureSpectator = false, authToken = "   "))

        // Signed-in participant runs background workers normally
        assertFalse(shouldSkipBackgroundWork(isPureSpectator = false, authToken = "valid-token"))

        // Reminder rescheduling inside background workers requires non-spectator + remindersEnabled
        assertFalse(shouldRescheduleRemindersAfterBackgroundWork(isPureSpectator = true, remindersEnabled = true))
        assertFalse(shouldRescheduleRemindersAfterBackgroundWork(isPureSpectator = true, remindersEnabled = false))
        assertFalse(shouldRescheduleRemindersAfterBackgroundWork(isPureSpectator = false, remindersEnabled = false))
        assertTrue(shouldRescheduleRemindersAfterBackgroundWork(isPureSpectator = false, remindersEnabled = true))

        // Shared WorkManager cancellation tag is non-blank
        assertTrue(BackgroundWorkCoordinator.PERSONAL_TRACKING_WORK_TAG.isNotBlank())
    }

    private fun assertSegmentProgresses(expected: List<Float>, actual: List<Float>) {
        assertEquals(5, actual.size)
        expected.forEachIndexed { idx, value ->
            assertEquals("Segment $idx mismatch", value, actual[idx], 0.0001f)
        }
    }
}

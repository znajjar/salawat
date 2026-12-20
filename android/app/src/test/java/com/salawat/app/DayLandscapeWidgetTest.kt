package com.salawat.app

import com.salawat.app.data.DailySchedule
import com.salawat.app.data.DecayCurve
import com.salawat.app.data.PrayerLog
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.data.PrayerScoringRule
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

    private val dummyRule = PrayerScoringRule(
        maxPoints = 100,
        minPoints = 20,
        graceMinutes = 15,
        curve = DecayCurve.Linear
    )

    private fun makeUpcoming(
        date: String = "2026-12-20",
        timezone: String = "Asia/Amman",
        offset: String = "+03:00",
        loggedPrayers: Map<PrayerName, Int> = emptyMap()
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
            val pts = loggedPrayers[prayer]
            val log = pts?.let {
                PrayerLog(
                    id = "log-${prayer.apiKey}",
                    groupId = "g1",
                    userId = "u1",
                    prayerDate = date,
                    prayer = prayer,
                    prayedAt = startIso,
                    loggedAt = startIso,
                    windowStart = startIso,
                    windowEnd = endIso,
                    points = it,
                    isLate = false
                )
            }
            PrayerScheduleItem(
                prayer = prayer,
                windowStart = startIso,
                windowEnd = endIso,
                rule = dummyRule,
                log = log
            )
        }
        return UpcomingSchedule(
            groupId = "g1",
            groupName = "Family",
            timezone = timezone,
            days = listOf(
                DailySchedule(
                    groupId = "g1",
                    date = date,
                    timezone = timezone,
                    latePoints = 10,
                    prayers = prayers
                )
            )
        )
    }

    @Test
    fun signedOutWidgetStillRendersLiveSkyWithSignInPrompt() {
        val nowMs = Instant.parse("2026-12-20T18:10:00+03:00").toEpochMilli()
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = null,
            nowMillis = nowMs,
            isSignedIn = false,
            fallbackZoneId = ZoneId.of("Asia/Amman")
        )

        assertEquals("Tap to sign in to Salawat", model.emptyMessage)
        assertFalse(model.needsNetworkRefresh)
        assertEquals("18:10", model.localClock)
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
        assertEquals("Dhuhr", model.frame.phaseLabel)
    }

    @Test
    fun resolvesDailyScoreProgressAndActiveCountdown() {
        val upcoming = makeUpcoming(
            loggedPrayers = mapOf(
                PrayerName.FAJR to 100,
                PrayerName.DHUHR to 95,
                PrayerName.ASR to 90
            )
        )
        val nowMs = Instant.parse("2026-12-20T16:15:00+03:00").toEpochMilli()
        val model = DayLandscapeWidgetStateResolver.resolve(
            upcoming = upcoming,
            nowMillis = nowMs,
            isSignedIn = true
        )

        assertNull(model.emptyMessage)
        assertFalse(model.needsNetworkRefresh)
        assertEquals(285, model.totalPointsToday)
        assertEquals(3, model.completedCount)
        assertEquals("Asr • 1h 45m left", model.statusPillText)
        assertEquals("Asr Golden", model.frame.phaseLabel)
        assertEquals("16:15", model.localClock)
        assertEquals("g1", model.groupId)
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

        // 17:52 -> Maghrib transition at 18:00 is earlier than 18:00 quarter-hour (equal),
        // test 19:12 where Isha at 19:20 is earlier than 19:15? No, 19:15 is earlier;
        // test 19:16 where Isha at 19:20 is earlier than 19:30 quarter-hour!
        val at1916 = Instant.parse("2026-12-20T19:16:00+03:00").toEpochMilli()
        val m2 = DayLandscapeWidgetStateResolver.resolve(upcoming, at1916, isSignedIn = true)
        assertEquals(
            Instant.parse("2026-12-20T19:20:00+03:00").toEpochMilli(),
            m2.nextRefreshAtMillis
        )
    }

    @Test
    fun capsBitmapDimensionsSafelyForRemoteViewsBinderLimit() {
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
}

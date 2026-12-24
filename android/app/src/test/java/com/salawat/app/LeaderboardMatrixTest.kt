package com.salawat.app

import com.salawat.app.data.GroupPrayerLogItem
import com.salawat.app.data.LeaderboardEntry
import com.salawat.app.data.PrayerName
import com.salawat.app.data.TimingStatus
import com.salawat.app.data.TodayPrayerSlot
import com.salawat.app.util.LeaderboardStripMode
import com.salawat.app.util.MatrixTileVisualState
import com.salawat.app.util.computeLeaderMargin
import com.salawat.app.util.computeOnTimePercentage
import com.salawat.app.util.computeTodayMatrixProgress
import com.salawat.app.util.formatCompactInstantTime
import com.salawat.app.util.formatCompactTime
import com.salawat.app.util.formatCompletedMonthPointsHeader
import com.salawat.app.util.formatLeaderMarginLabel
import com.salawat.app.util.formatMatrixPrayerLabel
import com.salawat.app.util.formatMatrixTileStatusLine
import com.salawat.app.util.formatMatrixTileTimeLine
import com.salawat.app.util.formatTodayContextChip
import com.salawat.app.util.hasTodayPrayerSlots
import com.salawat.app.util.isGoldLeaderEntry
import com.salawat.app.util.resolveLeaderboardStripMode
import com.salawat.app.util.resolveMatrixTileState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class LeaderboardMatrixTest {

    private fun sampleTodayLogJson(
        id: String = "log-1",
        userId: String = "u-1",
        displayName: String = "Zeyad",
        memberTimezone: Any = "Europe/Warsaw",
        prayerDate: String = "2026-12-23",
        prayer: String = "fajr",
        prayedAt: String = "2026-12-23T04:14:00Z",
        loggedAt: String = "2026-12-23T04:15:00Z",
        windowStart: String = "2026-12-23T04:10:00Z",
        windowEnd: String = "2026-12-23T06:20:00Z",
        isLate: Boolean = false,
        timingStatus: String = "on_time",
        inGracePeriod: Boolean = true,
        points: Int = 255
    ): JSONObject = JSONObject()
        .put("id", id)
        .put("user_id", userId)
        .put("display_name", displayName)
        .put("avatar_url", JSONObject.NULL)
        .put("role", "admin")
        .put("member_timezone", memberTimezone)
        .put("prayer_date", prayerDate)
        .put("prayer", prayer)
        .put("prayed_at", prayedAt)
        .put("logged_at", loggedAt)
        .put("window_start", windowStart)
        .put("window_end", windowEnd)
        .put("is_late", isLate)
        .put("timing_status", timingStatus)
        .put("elapsed_minutes", 4)
        .put("in_grace_period", inGracePeriod)
        .put("minutes_late", if (isLate) 18 else JSONObject.NULL)
        .put("logged_delay_minutes", 1)
        .put("is_backdated", false)
        .put("base_points", 150)
        .put("multiplier_pct", 170)
        .put("points", points)
        .put("day_logged_count", 4)
        .put("day_on_time_count", 3)
        .put("day_is_completed", false)
        .put("day_is_preserved", false)
        .put("day_completion_bonus", 0)

    private fun sampleEntryJson(
        rank: Int = 1,
        userId: String = "u-1",
        displayName: String = "Zeyad",
        totalPoints: Int = 3580,
        prayersLogged: Int = 26,
        onTimeCount: Int = 25,
        lateCount: Int = 1
    ): JSONObject = JSONObject()
        .put("rank", rank)
        .put("user_id", userId)
        .put("display_name", displayName)
        .put("role", "member")
        .put("total_points", totalPoints)
        .put("prayers_logged", prayersLogged)
        .put("on_time_count", onTimeCount)
        .put("late_count", lateCount)
        .put(
            "per_prayer_points",
            JSONObject()
                .put("fajr", 920)
                .put("dhuhr", 710)
                .put("asr", 680)
                .put("maghrib", 650)
                .put("isha", 620)
        )
        .put("active_streak", 14)
        .put("streak_status", "active")
        .put("weekly_multiplier", 1.7)
        .put("weekly_multiplier_pct", 170)
        .put("completed_days_count", 5)
        .put("day_completion_bonus_points", 250)

    @Test
    fun leaderboardEntryParsesAdditiveDailyMatrixFields() {
        val json = sampleEntryJson()
            .put("member_timezone", "Europe/Warsaw")
            .put("today_prayer_date", "2026-12-23")
            .put(
                "today_prayers",
                JSONArray()
                    .put(
                        sampleTodayLogJson(
                            id = "l-fajr",
                            prayer = "fajr",
                            timingStatus = "on_time",
                            inGracePeriod = true,
                            points = 255
                        )
                    )
                    .put(
                        sampleTodayLogJson(
                            id = "l-dhuhr",
                            prayer = "dhuhr",
                            isLate = true,
                            timingStatus = "late",
                            inGracePeriod = false,
                            points = 0
                        )
                    )
                    .put(
                        sampleTodayLogJson(
                            id = "l-asr",
                            prayer = "asr",
                            timingStatus = "on_time",
                            inGracePeriod = false,
                            points = 163
                        )
                    )
            )

        val entry = LeaderboardEntry.fromJson(json)
        assertEquals("Europe/Warsaw", entry.memberTimezone)
        assertEquals("2026-12-23", entry.todayPrayerDate)
        assertEquals(3, entry.todayPrayers.size)
        assertEquals(PrayerName.FAJR, entry.todayPrayers[0].prayer)
        assertTrue(entry.todayPrayers[0].inGracePeriod)
        assertEquals(255, entry.todayPrayers[0].points)
        assertEquals(TimingStatus.LATE, entry.todayPrayers[1].timingStatus)
        assertEquals(PrayerName.ASR, entry.todayPrayers[2].prayer)
        assertFalse(entry.todayPrayers[2].inGracePeriod)
    }

    @Test
    fun leaderboardEntryHandlesMissingAndNullDailyMatrixFieldsForBackwardCompatibility() {
        val legacyEntry = LeaderboardEntry.fromJson(sampleEntryJson())
        assertNull(legacyEntry.memberTimezone)
        assertNull(legacyEntry.todayPrayerDate)
        assertTrue(legacyEntry.todayPrayers.isEmpty())

        val nullFieldsJson = sampleEntryJson()
            .put("member_timezone", JSONObject.NULL)
            .put("today_prayer_date", JSONObject.NULL)
            .put("today_prayers", JSONObject.NULL)
        val nullFieldsEntry = LeaderboardEntry.fromJson(nullFieldsJson)
        assertNull(nullFieldsEntry.memberTimezone)
        assertNull(nullFieldsEntry.todayPrayerDate)
        assertTrue(nullFieldsEntry.todayPrayers.isEmpty())
    }

    @Test
    fun compactTimeFormattingRespects12HourAnd24HourModes() {
        assertEquals("12:05a", formatCompactTime(0, 5, use24Hour = false))
        assertEquals("5:14a", formatCompactTime(5, 14, use24Hour = false))
        assertEquals("12:00p", formatCompactTime(12, 0, use24Hour = false))
        assertEquals("3:21p", formatCompactTime(15, 21, use24Hour = false))
        assertEquals("00:05", formatCompactTime(0, 5, use24Hour = true))
        assertEquals("05:14", formatCompactTime(5, 14, use24Hour = true))
        assertEquals("15:21", formatCompactTime(15, 21, use24Hour = true))

        val warsaw = ZoneId.of("Europe/Warsaw") // UTC+1 in December
        assertEquals(
            "5:14a",
            formatCompactInstantTime("2026-12-23T04:14:00Z", warsaw, use24Hour = false)
        )
        assertEquals(
            "05:14",
            formatCompactInstantTime("2026-12-23T04:14:00Z", warsaw, use24Hour = true)
        )
        assertEquals("", formatCompactInstantTime("not-an-iso-timestamp", warsaw, use24Hour = true))
    }

    @Test
    fun goldLeaderTriggerAndMarginFormattingCoverTiesAndCompletedMonths() {
        assertFalse(isGoldLeaderEntry(winnerUserId = null, entryUserId = "u-1"))
        assertTrue(isGoldLeaderEntry(winnerUserId = "u-1", entryUserId = "u-1"))
        assertFalse(isGoldLeaderEntry(winnerUserId = "u-1", entryUserId = "u-2"))

        val first = LeaderboardEntry.fromJson(sampleEntryJson(rank = 1, userId = "u-1", totalPoints = 3580))
        val second = LeaderboardEntry.fromJson(sampleEntryJson(rank = 2, userId = "u-2", totalPoints = 3420))
        val tiedSecond = LeaderboardEntry.fromJson(sampleEntryJson(rank = 2, userId = "u-2", totalPoints = 3580))

        // Solo group omits margin
        assertNull(computeLeaderMargin(listOf(first), first))
        assertNull(formatLeaderMarginLabel(null, isMonthComplete = false))

        // Active month ahead & tied
        assertEquals(160, computeLeaderMargin(listOf(first, second), first))
        assertEquals("+160 pts ahead", formatLeaderMarginLabel(160, isMonthComplete = false))
        assertEquals(0, computeLeaderMargin(listOf(first, tiedSecond), first))
        assertEquals("Tied on points", formatLeaderMarginLabel(0, isMonthComplete = false))

        // Completed month ahead & tie-break
        assertEquals("Final \u00B7 +1,240 pts", formatLeaderMarginLabel(1240, isMonthComplete = true))
        assertEquals("Final \u00B7 Won on tie-break", formatLeaderMarginLabel(0, isMonthComplete = true))
    }

    @Test
    fun resolvesStripModesAcrossActivePastFutureAndUnconfiguredMembers() {
        val activeEntry = LeaderboardEntry.fromJson(
            sampleEntryJson()
                .put("member_timezone", "Asia/Amman")
                .put("today_prayer_date", "2026-12-23")
        )
        val unconfiguredEntry = LeaderboardEntry.fromJson(sampleEntryJson())
        val notRolledOverEntry = LeaderboardEntry.fromJson(
            sampleEntryJson().put("member_timezone", "America/New_York")
        )

        assertEquals(
            LeaderboardStripMode.TODAY_MATRIX,
            resolveLeaderboardStripMode(
                entry = activeEntry,
                isMonthComplete = false,
                anyEntryHasToday = true,
                isCurrentMonth = true
            )
        )
        assertEquals(
            LeaderboardStripMode.UNCONFIGURED_LOCATION,
            resolveLeaderboardStripMode(
                entry = unconfiguredEntry,
                isMonthComplete = false,
                anyEntryHasToday = true,
                isCurrentMonth = true
            )
        )
        // Completed past month always shows monthly points strip
        assertEquals(
            LeaderboardStripMode.COMPLETED_MONTH_POINTS,
            resolveLeaderboardStripMode(
                entry = unconfiguredEntry,
                isMonthComplete = true,
                anyEntryHasToday = false,
                isCurrentMonth = false
            )
        )
        // Future month with no todayPrayerDate omits bottom strip cleanly
        assertEquals(
            LeaderboardStripMode.NONE,
            resolveLeaderboardStripMode(
                entry = unconfiguredEntry,
                isMonthComplete = false,
                anyEntryHasToday = false,
                isCurrentMonth = false
            )
        )
        // Member whose timezone hasn't rolled into the month yet omits bottom strip cleanly
        assertEquals(
            LeaderboardStripMode.NONE,
            resolveLeaderboardStripMode(
                entry = notRolledOverEntry,
                isMonthComplete = false,
                anyEntryHasToday = true,
                isCurrentMonth = true
            )
        )
    }

    @Test
    fun formatsMatrixTilesContextChipsProgressAndPastMonthSummary() {
        assertEquals("Maghrib", formatMatrixPrayerLabel(PrayerName.MAGHRIB, abbreviate = false))
        assertEquals("Mag", formatMatrixPrayerLabel(PrayerName.MAGHRIB, abbreviate = true))

        val warsaw = ZoneId.of("Europe/Warsaw")
        val onTime = GroupPrayerLogItem.fromJson(
            sampleTodayLogJson(
                prayer = "fajr",
                prayedAt = "2026-12-23T04:14:00Z",
                timingStatus = "on_time",
                points = 255
            )
        )
        val late = GroupPrayerLogItem.fromJson(
            sampleTodayLogJson(
                prayer = "dhuhr",
                prayedAt = "2026-12-23T14:21:00Z",
                isLate = true,
                timingStatus = "late",
                points = 0
            )
        )
        val laterNextDay = GroupPrayerLogItem.fromJson(
            sampleTodayLogJson(
                prayer = "asr",
                prayerDate = "2026-12-23",
                prayedAt = "2026-12-24T09:00:00Z",
                isLate = true,
                timingStatus = "later_day",
                points = 0
            )
        )
        val laterMultiDay = GroupPrayerLogItem.fromJson(
            sampleTodayLogJson(
                prayer = "isha",
                prayerDate = "2026-12-23",
                prayedAt = "2026-12-26T09:00:00Z",
                isLate = true,
                timingStatus = "later_day",
                points = 0
            )
        )

        assertEquals("+255", formatMatrixTileStatusLine(onTime))
        assertEquals("Late", formatMatrixTileStatusLine(late))
        assertEquals("Later", formatMatrixTileStatusLine(laterNextDay))
        assertEquals("\u2014", formatMatrixTileStatusLine(null))

        assertEquals("5:14a", formatMatrixTileTimeLine(onTime, warsaw, use24Hour = false))
        assertEquals("15:21", formatMatrixTileTimeLine(late, warsaw, use24Hour = true))
        assertEquals("Next day", formatMatrixTileTimeLine(laterNextDay, warsaw, use24Hour = false))
        assertEquals("Dec 26", formatMatrixTileTimeLine(laterMultiDay, warsaw, use24Hour = false))
        assertEquals("", formatMatrixTileTimeLine(null, warsaw, use24Hour = false))

        val viewerDate = LocalDate.of(2026, 12, 23)
        assertNull(formatTodayContextChip("Asia/Amman", "Asia/Amman", "2026-12-23", viewerDate))
        assertEquals(
            "Warsaw",
            formatTodayContextChip("Europe/Warsaw", "Asia/Amman", "2026-12-23", viewerDate)
        )
        assertEquals(
            "Tokyo \u00B7 Dec 24",
            formatTodayContextChip("Asia/Tokyo", "Asia/Amman", "2026-12-24", viewerDate)
        )
        assertEquals(
            "Dec 22",
            formatTodayContextChip("Asia/Amman", "Asia/Amman", "2026-12-22", viewerDate)
        )

        val allFiveOnTimeLogs = PrayerName.entries.map { p ->
            GroupPrayerLogItem.fromJson(sampleTodayLogJson(id = "id-${p.apiKey}", prayer = p.apiKey))
        }
        val perfectProgress = computeTodayMatrixProgress(allFiveOnTimeLogs)
        assertEquals(5, perfectProgress.loggedCount)
        assertEquals(5, perfectProgress.onTimeCount)
        assertTrue(perfectProgress.allFiveOnTime)

        val mixedFive = allFiveOnTimeLogs.dropLast(1) + late.copy(prayer = PrayerName.ISHA)
        val mixedProgress = computeTodayMatrixProgress(mixedFive)
        assertEquals(5, mixedProgress.loggedCount)
        assertEquals(4, mixedProgress.onTimeCount)
        assertFalse(mixedProgress.allFiveOnTime)

        assertEquals(96, computeOnTimePercentage(onTimeCount = 25, prayersLogged = 26))
        assertEquals(0, computeOnTimePercentage(onTimeCount = 0, prayersLogged = 0))
        assertEquals(
            "November points",
            formatCompletedMonthPointsHeader("2026-11", YearMonth.of(2026, 12))
        )
    }

    @Test
    fun parsesAndRendersTodayPrayerSlotsWithGracefulLegacyFallback() {
        val jsonWithSlots = sampleEntryJson()
            .put("member_timezone", "Europe/Warsaw")
            .put("today_prayer_date", "2026-12-23")
            .put(
                "today_prayer_slots",
                JSONArray()
                    .put(JSONObject().put("prayer", "fajr").put("state", "on_time").put("window_end", "2026-12-23T06:20:00Z"))
                    .put(JSONObject().put("prayer", "dhuhr").put("state", "missed").put("window_end", "2026-12-23T12:20:00Z"))
                    .put(JSONObject().put("prayer", "asr").put("state", "open").put("window_end", "2026-12-23T14:25:00Z"))
                    .put(JSONObject().put("prayer", "maghrib").put("state", "upcoming").put("window_end", "2026-12-23T16:10:00Z"))
                    .put(JSONObject().put("prayer", "isha").put("state", "upcoming"))
            )

        val entry = LeaderboardEntry.fromJson(jsonWithSlots)
        assertTrue(hasTodayPrayerSlots(listOf(entry)))
        assertEquals(5, entry.todayPrayerSlots.size)

        val slotsByPrayer = entry.todayPrayerSlots.associateBy { it.prayer }
        val warsaw = ZoneId.of("Europe/Warsaw")

        // Open slot renders "Open" + compact window end time
        val asrSlot = slotsByPrayer[PrayerName.ASR]!!
        assertEquals(MatrixTileVisualState.OPEN, resolveMatrixTileState(log = null, slot = asrSlot))
        assertEquals("Open", formatMatrixTileStatusLine(log = null, slot = asrSlot))
        assertEquals("\u21923:25p", formatMatrixTileTimeLine(log = null, slot = asrSlot, memberZoneId = warsaw, use24Hour = false))
        assertEquals("\u219215:25", formatMatrixTileTimeLine(log = null, slot = asrSlot, memberZoneId = warsaw, use24Hour = true))

        // Missed slot renders "Missed" with empty time line
        val dhuhrSlot = slotsByPrayer[PrayerName.DHUHR]!!
        assertEquals(MatrixTileVisualState.MISSED, resolveMatrixTileState(log = null, slot = dhuhrSlot))
        assertEquals("Missed", formatMatrixTileStatusLine(log = null, slot = dhuhrSlot))
        assertEquals("", formatMatrixTileTimeLine(log = null, slot = dhuhrSlot, memberZoneId = warsaw, use24Hour = false))

        // Upcoming slot renders em-dash with empty time line
        val maghribSlot = slotsByPrayer[PrayerName.MAGHRIB]!!
        assertEquals(MatrixTileVisualState.UPCOMING, resolveMatrixTileState(log = null, slot = maghribSlot))
        assertEquals("\u2014", formatMatrixTileStatusLine(log = null, slot = maghribSlot))
        assertEquals("", formatMatrixTileTimeLine(log = null, slot = maghribSlot, memberZoneId = warsaw, use24Hour = false))

        // Absent / null slots fall back gracefully to EMPTY
        val legacyEntry = LeaderboardEntry.fromJson(
            sampleEntryJson().put("today_prayer_slots", JSONObject.NULL)
        )
        assertFalse(hasTodayPrayerSlots(listOf(legacyEntry)))
        assertTrue(legacyEntry.todayPrayerSlots.isEmpty())
        assertEquals(MatrixTileVisualState.EMPTY, resolveMatrixTileState(log = null, slot = null))
        assertEquals("\u2014", formatMatrixTileStatusLine(log = null, slot = null))
    }
}

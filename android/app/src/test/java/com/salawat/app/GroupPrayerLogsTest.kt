package com.salawat.app

import com.salawat.app.data.ApiClient
import com.salawat.app.data.DecayCurve
import com.salawat.app.data.GroupMember
import com.salawat.app.data.GroupPrayerLogItem
import com.salawat.app.data.GroupPrayerLogSort
import com.salawat.app.data.GroupPrayerLogsResponse
import com.salawat.app.data.GroupPrayerLogsSummary
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.TimingStatus
import com.salawat.app.ui.GroupPrayerLogsFilter
import com.salawat.app.ui.GroupPrayerLogsUiState
import com.salawat.app.util.computeWindowBarMetrics
import com.salawat.app.util.filterCompetingMembers
import com.salawat.app.util.formatBackdatedDelayNote
import com.salawat.app.util.formatDurationMinutes
import com.salawat.app.util.formatInstantDateTime
import com.salawat.app.util.formatLogDateHeader
import com.salawat.app.util.formatLogTimingOffset
import com.salawat.app.util.formatRelativeLoggedAt
import com.salawat.app.util.formatShortTimezoneLabel
import com.salawat.app.util.groupLogItemsByDay
import com.salawat.app.util.isDifferentTimezone
import com.salawat.app.util.resolvePrayerLogTimingStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class GroupPrayerLogsTest {

    private fun sampleItemJson(
        id: String = "b1c2d3e4-5f6a-4789-8012-3456789abcde",
        userId: String = "u-tariq-001",
        displayName: String = "Tariq",
        avatarUrl: Any = "https://api.dicebear.com/9.x/avataaars/png?seed=Tariq",
        memberTimezone: Any = "Europe/Warsaw",
        prayerDate: String = "2026-12-23",
        prayer: String = "fajr",
        prayedAt: String = "2026-12-23T04:38:00Z",
        loggedAt: String = "2026-12-23T05:16:00Z",
        windowStart: String = "2026-12-23T04:30:00Z",
        windowEnd: String = "2026-12-23T06:42:00Z",
        isLate: Boolean = false,
        timingStatus: String = "on_time",
        elapsedMinutes: Int = 8,
        inGracePeriod: Boolean = true,
        minutesLate: Any = JSONObject.NULL,
        loggedDelayMinutes: Int = 38,
        isBackdated: Boolean = true,
        basePoints: Int = 150,
        multiplierPct: Int = 160,
        points: Int = 240,
        dayLoggedCount: Int = 4,
        dayOnTimeCount: Int = 4,
        dayIsCompleted: Boolean = false,
        dayIsPreserved: Boolean = false,
        dayCompletionBonus: Int = 0
    ): JSONObject = JSONObject()
        .put("id", id)
        .put("user_id", userId)
        .put("display_name", displayName)
        .put("avatar_url", avatarUrl)
        .put("role", "member")
        .put("member_timezone", memberTimezone)
        .put("prayer_date", prayerDate)
        .put("prayer", prayer)
        .put("prayed_at", prayedAt)
        .put("logged_at", loggedAt)
        .put("window_start", windowStart)
        .put("window_end", windowEnd)
        .put("is_late", isLate)
        .put("timing_status", timingStatus)
        .put("elapsed_minutes", elapsedMinutes)
        .put("in_grace_period", inGracePeriod)
        .put("minutes_late", minutesLate)
        .put("logged_delay_minutes", loggedDelayMinutes)
        .put("is_backdated", isBackdated)
        .put("base_points", basePoints)
        .put("multiplier_pct", multiplierPct)
        .put("points", points)
        .put("day_logged_count", dayLoggedCount)
        .put("day_on_time_count", dayOnTimeCount)
        .put("day_is_completed", dayIsCompleted)
        .put("day_is_preserved", dayIsPreserved)
        .put("day_completion_bonus", dayCompletionBonus)

    @Test
    fun deserializesFullGroupPrayerLogsResponseFieldForField() {
        val raw = JSONObject()
            .put("group_id", "8e3a1c20-4f7c-4e8a-9b11-1d2e3f4a5b6c")
            .put("month", "2026-12")
            .put("timezone", "Asia/Amman")
            .put("is_month_complete", false)
            .put("sort", "recent")
            .put(
                "summary",
                JSONObject()
                    .put("total_logs", 18)
                    .put("on_time_count", 14)
                    .put("late_count", 3)
                    .put("later_day_count", 1)
                    .put("total_prayer_points", 2410)
                    .put("completed_days_count", 2)
                    .put("day_completion_bonus_points", 100)
            )
            .put(
                "items",
                JSONArray()
                    .put(sampleItemJson())
                    .put(
                        sampleItemJson(
                            id = "log-late-1",
                            userId = "u-omar-002",
                            displayName = "Omar",
                            avatarUrl = JSONObject.NULL,
                            memberTimezone = JSONObject.NULL,
                            prayer = "dhuhr",
                            isLate = true,
                            timingStatus = "late",
                            elapsedMinutes = 200,
                            inGracePeriod = false,
                            minutesLate = 12,
                            loggedDelayMinutes = 0,
                            isBackdated = false,
                            basePoints = 0,
                            multiplierPct = 100,
                            points = 0,
                            dayLoggedCount = 5,
                            dayOnTimeCount = 4,
                            dayIsCompleted = false,
                            dayIsPreserved = true,
                            dayCompletionBonus = 0
                        )
                    )
                    .put(
                        sampleItemJson(
                            id = "log-later-day-1",
                            userId = "u-zaid-003",
                            displayName = "Zaid",
                            prayer = "isha",
                            isLate = true,
                            timingStatus = "later_day",
                            minutesLate = 640,
                            inGracePeriod = false,
                            isBackdated = false,
                            dayLoggedCount = 5,
                            dayOnTimeCount = 5,
                            dayIsCompleted = true,
                            dayCompletionBonus = 50
                        )
                    )
            )
            .put("next_cursor", "eyJzIjoicmVjZW50In0")
            .put("has_more", true)

        val response = GroupPrayerLogsResponse.fromJson(raw)
        assertEquals("8e3a1c20-4f7c-4e8a-9b11-1d2e3f4a5b6c", response.groupId)
        assertEquals("2026-12", response.month)
        assertEquals("Asia/Amman", response.timezone)
        assertFalse(response.isMonthComplete)
        assertEquals(GroupPrayerLogSort.RECENT, response.sort)
        assertEquals("eyJzIjoicmVjZW50In0", response.nextCursor)
        assertTrue(response.hasMore)

        assertEquals(18, response.summary.totalLogs)
        assertEquals(14, response.summary.onTimeCount)
        assertEquals(3, response.summary.lateCount)
        assertEquals(1, response.summary.laterDayCount)
        assertEquals(2410, response.summary.totalPrayerPoints)
        assertEquals(2, response.summary.completedDaysCount)
        assertEquals(100, response.summary.dayCompletionBonusPoints)

        assertEquals(3, response.items.size)
        val first = response.items[0]
        assertEquals("b1c2d3e4-5f6a-4789-8012-3456789abcde", first.id)
        assertEquals("Tariq", first.displayName)
        assertEquals("Europe/Warsaw", first.memberTimezone)
        assertEquals(PrayerName.FAJR, first.prayer)
        assertEquals(TimingStatus.ON_TIME, first.timingStatus)
        assertFalse(first.isLate)
        assertEquals(8, first.elapsedMinutes)
        assertTrue(first.inGracePeriod)
        assertNull(first.minutesLate)
        assertEquals(38, first.loggedDelayMinutes)
        assertTrue(first.isBackdated)
        assertEquals(150, first.basePoints)
        assertEquals(160, first.multiplierPct)
        assertEquals(240, first.points)
        assertEquals(4, first.dayLoggedCount)
        assertEquals(4, first.dayOnTimeCount)
        assertFalse(first.dayIsCompleted)
        assertFalse(first.dayIsPreserved)
        assertEquals(0, first.dayCompletionBonus)

        val second = response.items[1]
        assertNull(second.avatarUrl)
        assertNull(second.memberTimezone)
        assertEquals(TimingStatus.LATE, second.timingStatus)
        assertEquals(12, second.minutesLate)
        assertTrue(second.dayIsPreserved)

        val third = response.items[2]
        assertEquals(TimingStatus.LATER_DAY, third.timingStatus)
        assertEquals(640, third.minutesLate)
        assertTrue(third.dayIsCompleted)
        assertEquals(50, third.dayCompletionBonus)
    }

    @Test
    fun buildsGroupLeaderboardLogsQueryPathCorrectly() {
        val minimal = ApiClient.buildGroupLeaderboardLogsPath(
            groupId = "grp-1",
            month = "2026-12"
        )
        assertEquals(
            "/api/groups/grp-1/leaderboard/logs?month=2026-12&sort=recent&limit=50",
            minimal
        )

        val filtered = ApiClient.buildGroupLeaderboardLogsPath(
            groupId = "grp-1",
            month = "2026-12",
            userId = "u-1",
            prayer = PrayerName.MAGHRIB,
            status = TimingStatus.LATER_DAY,
            sort = GroupPrayerLogSort.PRAYER_TIME,
            limit = 500,
            cursor = "abc+def=="
        )
        assertEquals(
            "/api/groups/grp-1/leaderboard/logs?month=2026-12&user_id=u-1&prayer=maghrib&status=later_day&sort=prayer_time&limit=200&cursor=abc%2Bdef%3D%3D",
            filtered
        )
    }

    @Test
    fun resolvesThreeTierTimingStatusForTodayScreenParity() {
        val dayEnd = "2026-12-24T02:12:00Z" // Next day's Fajr

        // On time
        assertEquals(
            TimingStatus.ON_TIME,
            resolvePrayerLogTimingStatus(
                prayer = PrayerName.FAJR,
                isLate = false,
                prayedAtIso = "2026-12-23T03:00:00Z",
                dayEndIso = dayEnd
            )
        )

        // Late on same prayer day (afternoon)
        assertEquals(
            TimingStatus.LATE,
            resolvePrayerLogTimingStatus(
                prayer = PrayerName.FAJR,
                isLate = true,
                prayedAtIso = "2026-12-23T11:00:00Z",
                dayEndIso = dayEnd
            )
        )

        // Late post-midnight, still before Isha window end => same prayer day => Late
        assertEquals(
            TimingStatus.LATE,
            resolvePrayerLogTimingStatus(
                prayer = PrayerName.MAGHRIB,
                isLate = true,
                prayedAtIso = "2026-12-24T01:30:00Z",
                dayEndIso = dayEnd
            )
        )

        // Exact boundary: prayed_at == isha_window_end => Later Day
        assertEquals(
            TimingStatus.LATER_DAY,
            resolvePrayerLogTimingStatus(
                prayer = PrayerName.ASR,
                isLate = true,
                prayedAtIso = dayEnd,
                dayEndIso = dayEnd
            )
        )

        // Made up on a subsequent day => Later Day
        assertEquals(
            TimingStatus.LATER_DAY,
            resolvePrayerLogTimingStatus(
                prayer = PrayerName.DHUHR,
                isLate = true,
                prayedAtIso = "2026-12-25T10:00:00Z",
                dayEndIso = dayEnd
            )
        )

        // Late Isha is always Later Day even if dayEndIso is unavailable
        assertEquals(
            TimingStatus.LATER_DAY,
            resolvePrayerLogTimingStatus(
                prayer = PrayerName.ISHA,
                isLate = true,
                prayedAtIso = "2026-12-24T05:00:00Z",
                dayEndIso = null
            )
        )
    }

    @Test
    fun formatsOffsetsBackdateNotesTimezonesAndRelativeTimestamps() {
        val atStartItem = GroupPrayerLogItem.fromJson(sampleItemJson(elapsedMinutes = 0, isLate = false))
        assertEquals("at start", formatLogTimingOffset(atStartItem))

        val onTimeItem = GroupPrayerLogItem.fromJson(sampleItemJson(elapsedMinutes = 8, isLate = false))
        assertEquals("+8m", formatLogTimingOffset(onTimeItem))

        val hourOffsetItem = GroupPrayerLogItem.fromJson(sampleItemJson(elapsedMinutes = 75, isLate = false))
        assertEquals("+1h 15m", formatLogTimingOffset(hourOffsetItem))

        val lateItem = GroupPrayerLogItem.fromJson(
            sampleItemJson(isLate = true, timingStatus = "late", minutesLate = 6)
        )
        assertEquals("+6m late", formatLogTimingOffset(lateItem))

        val multiDayLateItem = GroupPrayerLogItem.fromJson(
            sampleItemJson(isLate = true, timingStatus = "later_day", minutesLate = 3060)
        )
        assertEquals("+2d 3h late", formatLogTimingOffset(multiDayLateItem))

        assertEquals("Logged 38m later", formatBackdatedDelayNote(38))
        assertEquals("Logged 2h 15m later", formatBackdatedDelayNote(135))
        assertEquals("1h", formatDurationMinutes(60))

        // Timezone comparison and short labels
        assertTrue(isDifferentTimezone("Europe/Warsaw", "Asia/Amman"))
        assertFalse(isDifferentTimezone("Asia/Amman", "Asia/Amman"))
        assertFalse(isDifferentTimezone(null, "Asia/Amman"))
        assertEquals("Warsaw", formatShortTimezoneLabel("Europe/Warsaw"))
        assertEquals("New York", formatShortTimezoneLabel("America/New_York"))
        assertEquals("Buenos Aires", formatShortTimezoneLabel("America/Argentina/Buenos_Aires"))

        // Instant formatting in member timezone vs viewer timezone
        val warsaw = ZoneId.of("Europe/Warsaw")
        val amman = ZoneId.of("Asia/Amman")
        assertEquals("Dec 23, 5:38 AM", formatInstantDateTime("2026-12-23T04:38:00Z", warsaw, use24Hour = false))
        assertEquals("Dec 23, 05:38", formatInstantDateTime("2026-12-23T04:38:00Z", warsaw, use24Hour = true))
        assertEquals("Dec 23, 7:38 AM", formatInstantDateTime("2026-12-23T04:38:00Z", amman, use24Hour = false))

        // Relative logged_at formatting
        val now = Instant.parse("2026-12-23T12:00:00Z")
        assertEquals("just now", formatRelativeLoggedAt("2026-12-23T11:59:30Z", now, amman))
        assertEquals("12m ago", formatRelativeLoggedAt("2026-12-23T11:48:00Z", now, amman))
        assertEquals("2h ago", formatRelativeLoggedAt("2026-12-23T09:30:00Z", now, amman))
        assertEquals("3d ago", formatRelativeLoggedAt("2026-12-20T12:00:00Z", now, amman))
        assertEquals("Dec 10", formatRelativeLoggedAt("2026-12-10T12:00:00Z", now, amman))
        assertEquals("Dec 10, 2025", formatRelativeLoggedAt("2025-12-10T12:00:00Z", now, amman))

        // Sticky date header labels
        val today = LocalDate.of(2026, 12, 23)
        assertEquals("Today \u00B7 Wed, Dec 23", formatLogDateHeader(today, today))
        assertEquals("Yesterday \u00B7 Tue, Dec 22", formatLogDateHeader(today.minusDays(1), today))
        assertEquals("Mon, Dec 21", formatLogDateHeader(LocalDate.of(2026, 12, 21), today))
        assertEquals("Wed, Dec 31, 2025", formatLogDateHeader(LocalDate.of(2025, 12, 31), today))
    }

    @Test
    fun groupsByDayCorrectlyInBothSortModesIncludingPostMidnightIsha() {
        val amman = ZoneId.of("Asia/Amman") // UTC+3
        val postMidnightIsha = GroupPrayerLogItem.fromJson(
            sampleItemJson(
                id = "isha-post-midnight",
                prayerDate = "2026-12-22",
                prayer = "isha",
                prayedAt = "2026-12-22T22:30:00Z", // 01:30 AM on Dec 23 in Amman
                loggedAt = "2026-12-22T22:31:00Z", // 01:31 AM on Dec 23 in Amman
                dayIsCompleted = true,
                dayCompletionBonus = 50
            )
        )
        val morningFajr = GroupPrayerLogItem.fromJson(
            sampleItemJson(
                id = "fajr-today",
                prayerDate = "2026-12-23",
                prayer = "fajr",
                prayedAt = "2026-12-23T02:30:00Z", // 05:30 AM on Dec 23 in Amman
                loggedAt = "2026-12-23T02:31:00Z",
                dayIsCompleted = false
            )
        )

        // In PRAYER_TIME sort, post-midnight Isha belongs to its prayer_date (Dec 22)
        val byPrayerTime = groupLogItemsByDay(
            items = listOf(morningFajr, postMidnightIsha),
            sort = GroupPrayerLogSort.PRAYER_TIME,
            viewerZoneId = amman
        )
        assertEquals(2, byPrayerTime.size)
        assertEquals(LocalDate.of(2026, 12, 23), byPrayerTime[0].date)
        assertEquals(LocalDate.of(2026, 12, 22), byPrayerTime[1].date)
        assertEquals(1, byPrayerTime[1].completedMemberCount)

        // In RECENT sort, both were logged on Dec 23 in Amman so they group under Dec 23
        val byRecent = groupLogItemsByDay(
            items = listOf(morningFajr, postMidnightIsha),
            sort = GroupPrayerLogSort.RECENT,
            viewerZoneId = amman
        )
        assertEquals(1, byRecent.size)
        assertEquals(LocalDate.of(2026, 12, 23), byRecent[0].date)
        assertEquals(2, byRecent[0].items.size)
    }

    @Test
    fun computesPrayerWindowBarMetricsForOnTimeAndLateLogs() {
        val linearRule = PrayerScoringRule(
            maxPoints = 150,
            minPoints = 30,
            graceMinutes = 15,
            curve = DecayCurve.Linear
        )
        // Window is 120m (04:30 -> 06:30), prayed at 05:00 (+30m => 0.25), grace 15m (0.125)
        val onTime = GroupPrayerLogItem.fromJson(
            sampleItemJson(
                windowStart = "2026-12-23T04:30:00Z",
                windowEnd = "2026-12-23T06:30:00Z",
                prayedAt = "2026-12-23T05:00:00Z",
                isLate = false,
                elapsedMinutes = 30
            )
        )
        val onTimeMetrics = computeWindowBarMetrics(onTime, linearRule)
        assertFalse(onTimeMetrics.isLate)
        assertEquals(1f, onTimeMetrics.windowEndFraction, 0.001f)
        assertEquals(0.125f, onTimeMetrics.graceFraction, 0.001f)
        assertEquals(0.25f, onTimeMetrics.markerFraction, 0.001f)
        assertEquals(15, onTimeMetrics.graceMinutes)

        // Flat rule has no grace zone
        val flatMetrics = computeWindowBarMetrics(
            onTime,
            linearRule.copy(curve = DecayCurve.Flat)
        )
        assertEquals(0f, flatMetrics.graceFraction, 0.001f)
        assertNull(flatMetrics.graceMinutes)

        // Late log pushes marker past windowEndFraction (0.76)
        val late = GroupPrayerLogItem.fromJson(
            sampleItemJson(
                windowStart = "2026-12-23T04:30:00Z",
                windowEnd = "2026-12-23T06:30:00Z",
                prayedAt = "2026-12-23T07:15:00Z",
                isLate = true,
                timingStatus = "late",
                minutesLate = 45
            )
        )
        val lateMetrics = computeWindowBarMetrics(late, linearRule)
        assertTrue(lateMetrics.isLate)
        assertEquals(0.76f, lateMetrics.windowEndFraction, 0.001f)
        assertTrue(lateMetrics.markerFraction > lateMetrics.windowEndFraction)
        assertTrue(lateMetrics.markerFraction < 1f)
    }

    @Test
    fun beginLoadClearsStaleItemsSummaryCursorAndMonthCompleteOnFilterOrMonthChange() {
        val sampleItem = GroupPrayerLogItem.fromJson(sampleItemJson())
        val sampleSummary = GroupPrayerLogsSummary(
            totalLogs = 18,
            onTimeCount = 14,
            lateCount = 3,
            laterDayCount = 1,
            totalPrayerPoints = 2410,
            completedDaysCount = 2,
            dayCompletionBonusPoints = 100
        )
        val initialFilter = GroupPrayerLogsFilter(sort = GroupPrayerLogSort.RECENT)
        val sampleResponse = GroupPrayerLogsResponse(
            groupId = "grp-1",
            month = "2026-11",
            timezone = "Asia/Amman",
            isMonthComplete = true,
            sort = GroupPrayerLogSort.RECENT,
            summary = sampleSummary,
            items = listOf(sampleItem),
            nextCursor = "cursor-nov-recent",
            hasMore = true
        )
        val loaded = GroupPrayerLogsUiState(
            groupId = "grp-1",
            month = "2026-11",
            filter = initialFilter,
            loadedFilter = initialFilter,
            response = sampleResponse,
            items = listOf(sampleItem),
            summary = sampleSummary,
            timezone = "Asia/Amman",
            isMonthComplete = true,
            nextCursor = "cursor-nov-recent",
            hasMore = true
        )

        // Pure same-query refresh keeps items and summary while loading
        assertTrue(loaded.canLoadMoreFor("grp-1", "2026-11"))
        val refreshing = loaded.beginLoad("grp-1", "2026-11", initialFilter, reset = true)
        assertTrue(refreshing.isLoading)
        assertEquals(1, refreshing.items.size)
        assertEquals("cursor-nov-recent", refreshing.nextCursor)
        assertFalse(refreshing.canLoadMoreFor("grp-1", "2026-11"))

        // Changing sort clears stale items, summary, response, cursor, hasMore, and isMonthComplete
        val sortFilter = initialFilter.copy(sort = GroupPrayerLogSort.PRAYER_TIME)
        val afterSort = loaded.beginLoad("grp-1", "2026-11", sortFilter, reset = true)
        assertTrue(afterSort.isLoading)
        assertTrue(afterSort.items.isEmpty())
        assertNull(afterSort.response)
        assertNull(afterSort.nextCursor)
        assertNull(afterSort.loadedFilter)
        assertFalse(afterSort.hasMore)
        assertFalse(afterSort.isMonthComplete)
        assertEquals(0, afterSort.summary.totalLogs)
        assertFalse(afterSort.canLoadMoreFor("grp-1", "2026-11"))

        // Changing month also clears response, summary, isMonthComplete, items, and cursor
        val afterMonth = loaded.beginLoad("grp-1", "2026-12", initialFilter, reset = true)
        assertTrue(afterMonth.isLoading)
        assertEquals("2026-12", afterMonth.month)
        assertTrue(afterMonth.items.isEmpty())
        assertNull(afterMonth.response)
        assertNull(afterMonth.nextCursor)
        assertFalse(afterMonth.hasMore)
        assertFalse(afterMonth.isMonthComplete)
        assertEquals(0, afterMonth.summary.totalLogs)
        assertFalse(afterMonth.canLoadMoreFor("grp-1", "2026-12"))

        // Guard rejects stale cursor if active month does not match loaded month
        assertFalse(loaded.canLoadMoreFor("grp-1", "2026-12"))
    }

    @Test
    fun memberFilterListExcludesSpectatorsAndDetectsStaleDemotedFilter() {
        val members = listOf(
            GroupMember("u-admin", "Omar", null, null, "admin", "2026-12-01T08:00:00Z", "Asia/Amman"),
            GroupMember("u-member", "Zaid", null, null, "member", "2026-12-02T08:00:00Z", "Asia/Amman"),
            GroupMember("u-spec", "Mom", null, null, "spectator", "2026-12-03T08:00:00Z", null)
        )
        val competing = filterCompetingMembers(members)
        assertEquals(listOf("u-admin", "u-member"), competing.map { it.userId })
        assertFalse(competing.any { it.userId == "u-spec" })

        val filter = GroupPrayerLogsFilter(userId = "u-spec")
        val stillValid = competing.any { it.userId == filter.userId }
        assertFalse(stillValid)
    }
}

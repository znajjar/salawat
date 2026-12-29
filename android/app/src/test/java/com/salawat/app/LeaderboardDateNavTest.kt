package com.salawat.app

import com.salawat.app.data.ApiClient
import com.salawat.app.data.LeaderboardResponse
import com.salawat.app.util.canStepLeaderboardNextDay
import com.salawat.app.util.canStepLeaderboardNextMonth
import com.salawat.app.util.formatLeaderboardBarDate
import com.salawat.app.util.formatLeaderboardEyebrowDate
import com.salawat.app.util.formatLeaderboardFinalDateLabel
import com.salawat.app.util.formatLeaderboardMonthRange
import com.salawat.app.util.parseIsoLocalDateOrNull
import com.salawat.app.util.stepLeaderboardDay
import com.salawat.app.util.stepLeaderboardMonth
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LeaderboardDateNavTest {

    @Test
    fun stepsDaysAcrossMonthYearAndLeapYearBoundariesWithoutExceedingToday() {
        val today = LocalDate.of(2026, 12, 29)

        // Stepping backwards across month boundary: Dec 1 -> Nov 30
        assertEquals(
            LocalDate.of(2026, 11, 30),
            stepLeaderboardDay(LocalDate.of(2026, 12, 1), -1, today)
        )
        // Stepping backwards across year boundary: Jan 1, 2026 -> Dec 31, 2025
        assertEquals(
            LocalDate.of(2025, 12, 31),
            stepLeaderboardDay(LocalDate.of(2026, 1, 1), -1, today)
        )
        // Stepping forward across month boundary: Nov 30 -> Dec 1
        assertEquals(
            LocalDate.of(2026, 12, 1),
            stepLeaderboardDay(LocalDate.of(2026, 11, 30), 1, today)
        )
        // Non-leap year: Mar 1, 2026 - 1d -> Feb 28, 2026
        assertEquals(
            LocalDate.of(2026, 2, 28),
            stepLeaderboardDay(LocalDate.of(2026, 3, 1), -1, today)
        )
        // Leap year: Mar 1, 2024 - 1d -> Feb 29, 2024 -> Feb 28, 2024
        val leapToday = LocalDate.of(2024, 3, 10)
        val feb29 = stepLeaderboardDay(LocalDate.of(2024, 3, 1), -1, leapToday)
        assertEquals(LocalDate.of(2024, 2, 29), feb29)
        assertEquals(LocalDate.of(2024, 2, 28), stepLeaderboardDay(feb29, -1, leapToday))

        // Strictly clamped at today (never allows future dates)
        assertEquals(today, stepLeaderboardDay(today, 1, today))
        assertEquals(today, stepLeaderboardDay(LocalDate.of(2026, 12, 24), 10, today))
        assertEquals(today, stepLeaderboardDay(LocalDate.of(2027, 1, 5), 0, today))
    }

    @Test
    fun stepsMonthsLandingOnLastDayOfPastMonthsAndClampingToToday() {
        val today = LocalDate.of(2026, 12, 29)

        // Prev month from Today (Dec 29) -> last day of Nov (Nov 30)
        assertEquals(
            LocalDate.of(2026, 11, 30),
            stepLeaderboardMonth(LocalDate.of(2026, 12, 29), -1, today)
        )
        // Prev month from mid-month (Dec 24) -> last day of Nov (Nov 30)
        assertEquals(
            LocalDate.of(2026, 11, 30),
            stepLeaderboardMonth(LocalDate.of(2026, 12, 24), -1, today)
        )
        // Prev month from Nov 30 -> Oct 31
        assertEquals(
            LocalDate.of(2026, 10, 31),
            stepLeaderboardMonth(LocalDate.of(2026, 11, 30), -1, today)
        )
        // Next month from Oct 31 -> Nov 30 (last day of Nov)
        assertEquals(
            LocalDate.of(2026, 11, 30),
            stepLeaderboardMonth(LocalDate.of(2026, 10, 31), 1, today)
        )
        // Next month from Nov 30 -> clamped to Dec 29 (today), NEVER Dec 31
        assertEquals(
            LocalDate.of(2026, 12, 29),
            stepLeaderboardMonth(LocalDate.of(2026, 11, 30), 1, today)
        )
        // Forward month jump while already in current month (Dec 24 or Dec 29) is a no-op
        assertEquals(
            LocalDate.of(2026, 12, 24),
            stepLeaderboardMonth(LocalDate.of(2026, 12, 24), 1, today)
        )
        assertEquals(
            LocalDate.of(2026, 12, 29),
            stepLeaderboardMonth(LocalDate.of(2026, 12, 29), 1, today)
        )
        // Large forward jump from past month clamps to today
        assertEquals(
            today,
            stepLeaderboardMonth(LocalDate.of(2026, 8, 15), 12, today)
        )

        // Leap year month jumps: Mar 2024 - 1m -> Feb 29, 2024; Feb 29, 2024 - 12m -> Feb 28, 2023
        val leapToday = LocalDate.of(2024, 3, 20)
        assertEquals(
            LocalDate.of(2024, 2, 29),
            stepLeaderboardMonth(leapToday, -1, leapToday)
        )
        assertEquals(
            LocalDate.of(2023, 2, 28),
            stepLeaderboardMonth(LocalDate.of(2024, 2, 29), -12, leapToday)
        )
        // Non-leap year: Mar 2026 - 1m -> Feb 28, 2026
        assertEquals(
            LocalDate.of(2026, 2, 28),
            stepLeaderboardMonth(LocalDate.of(2026, 3, 15), -1, today)
        )
    }

    @Test
    fun enforcesExactNextDayAndNextMonthGuardsAcrossAllThreeStates() {
        val today = LocalDate.of(2026, 12, 29)

        // 1. Today (Dec 29): BOTH next-day and next-month are disabled
        assertFalse(canStepLeaderboardNextDay(today, today))
        assertFalse(canStepLeaderboardNextMonth(today, today))

        // 2. Past day in current month (Dec 24): next-day ENABLED, next-month DISABLED
        val pastInCurrentMonth = LocalDate.of(2026, 12, 24)
        assertTrue(canStepLeaderboardNextDay(pastInCurrentMonth, today))
        assertFalse(canStepLeaderboardNextMonth(pastInCurrentMonth, today))

        // 3. Past month final day (Nov 30) & earlier day (Nov 15): BOTH enabled
        val pastMonthEnd = LocalDate.of(2026, 11, 30)
        val pastMonthMid = LocalDate.of(2026, 11, 15)
        assertTrue(canStepLeaderboardNextDay(pastMonthEnd, today))
        assertTrue(canStepLeaderboardNextMonth(pastMonthEnd, today))
        assertTrue(canStepLeaderboardNextDay(pastMonthMid, today))
        assertTrue(canStepLeaderboardNextMonth(pastMonthMid, today))
    }

    @Test
    fun formatsHistoricalLabelsAndBuildsLeaderboardDatePathAndParsesSnapshotResponse() {
        val today = LocalDate.of(2026, 12, 29)

        assertEquals("Tue, Dec 29", formatLeaderboardBarDate(today, today))
        assertEquals("Thu, Dec 24", formatLeaderboardBarDate(LocalDate.of(2026, 12, 24), today))
        assertEquals("Wed, Dec 31, 2025", formatLeaderboardBarDate(LocalDate.of(2025, 12, 31), today))

        assertEquals("Dec 1", formatLeaderboardMonthRange(LocalDate.of(2026, 12, 1)))
        assertEquals("Dec 1\u201324", formatLeaderboardMonthRange(LocalDate.of(2026, 12, 24)))
        assertEquals("DEC 24", formatLeaderboardEyebrowDate(LocalDate.of(2026, 12, 24)))
        assertEquals("Final \u00B7 Nov 30", formatLeaderboardFinalDateLabel(LocalDate.of(2026, 11, 30)))

        assertEquals(LocalDate.of(2026, 12, 24), parseIsoLocalDateOrNull("2026-12-24"))
        assertNull(parseIsoLocalDateOrNull("invalid"))
        assertNull(parseIsoLocalDateOrNull(null))

        // API path helper prefers ?date= when supplied, preserves ?month= fallback
        assertEquals(
            "/api/groups/grp-1/leaderboard?date=2026-12-24",
            ApiClient.buildLeaderboardPath(groupId = "grp-1", month = "2026-12", date = "2026-12-24")
        )
        assertEquals(
            "/api/groups/grp-1/leaderboard?month=2026-11",
            ApiClient.buildLeaderboardPath(groupId = "grp-1", month = "2026-11", date = null)
        )
        assertEquals(
            "/api/groups/grp-1/leaderboard",
            ApiClient.buildLeaderboardPath(groupId = "grp-1", month = null, date = null)
        )

        // Response JSON parsing with new snapshot fields + legacy backward compatibility
        val snapshotJson = JSONObject()
            .put("group_id", "grp-1")
            .put("month", "2026-12")
            .put("timezone", "Asia/Amman")
            .put("is_month_complete", false)
            .put("winner_user_id", "u-1")
            .put("as_of_date", "2026-12-24")
            .put("is_historical_snapshot", true)
            .put("entries", JSONArray())

        val snapshot = LeaderboardResponse.fromJson(snapshotJson)
        assertEquals("2026-12-24", snapshot.asOfDate)
        assertTrue(snapshot.isHistoricalSnapshot)
        assertFalse(snapshot.isMonthComplete)

        val legacyJson = JSONObject()
            .put("group_id", "grp-1")
            .put("month", "2026-11")
            .put("timezone", "Asia/Amman")
            .put("is_month_complete", true)
            .put("winner_user_id", JSONObject.NULL)
            .put("entries", JSONArray())

        val legacy = LeaderboardResponse.fromJson(legacyJson)
        assertNull(legacy.asOfDate)
        assertFalse(legacy.isHistoricalSnapshot)
        assertTrue(legacy.isMonthComplete)
        assertNull(legacy.winnerUserId)
    }
}

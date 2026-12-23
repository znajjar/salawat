package com.salawat.app

import com.salawat.app.data.DailySchedule
import com.salawat.app.data.DeleteLogResponse
import com.salawat.app.data.GroupScoringConfig
import com.salawat.app.data.LeaderboardEntry
import com.salawat.app.data.PrayerLogMutationResponse
import com.salawat.app.data.PrayerName
import com.salawat.app.data.StreakStatus
import com.salawat.app.data.StreakWeekDay
import com.salawat.app.data.UserStreakResponse
import com.salawat.app.data.UserStreakSummary
import com.salawat.app.data.WeekDayStatus
import com.salawat.app.ui.components.buildAtRiskMessage
import com.salawat.app.ui.components.formatAtRiskCountdown
import com.salawat.app.ui.components.formatWeekdayLabel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class StreakModelsTest {

    private fun sampleRuleJson(): JSONObject = JSONObject()
        .put("max_points", 100)
        .put("min_points", 20)
        .put("grace_minutes", 15)
        .put("curve", JSONObject().put("type", "linear"))

    private fun sampleStreakJson(): JSONObject = JSONObject()
        .put("active_streak", 10)
        .put("streak_status", "at_risk")
        .put("streak_at_risk", true)
        .put("active_prayer_date", "2026-12-23")
        .put("active_day_completed", false)
        .put("active_day_preserved", false)
        .put("active_day_isha_logged", false)
        .put("active_day_isha_start", "2026-12-23T15:30:00Z")
        .put("active_day_isha_end", "2026-12-24T02:12:00Z")
        .put("at_risk_window_minutes", 60)
        .put("week_start", "2026-12-20")
        .put("week_end", "2026-12-26")
        .put("week_completed_days", 2)
        .put("week_preserved_days", 1)
        .put("week_streak_days", 3)
        .put(
            "week_days",
            JSONArray()
                .put(dayJson("2026-12-20", "sun", "before_signup", 0, 0, 0, 0, false, false))
                .put(dayJson("2026-12-21", "mon", "completed", 5, 5, 0, 5, true, false))
                .put(dayJson("2026-12-22", "tue", "preserved", 5, 4, 1, 5, true, false))
                .put(dayJson("2026-12-23", "wed", "at_risk", 4, 4, 0, 4, false, true))
                .put(dayJson("2026-12-24", "thu", "in_progress", 2, 2, 0, 2, false, false))
                .put(dayJson("2026-12-25", "fri", "missed", 3, 2, 1, 3, false, false))
                .put(dayJson("2026-12-26", "sat", "upcoming", 0, 0, 0, 0, false, false))
        )

    private fun dayJson(
        date: String,
        weekday: String,
        status: String,
        logged: Int,
        onTime: Int,
        late: Int,
        sameDay: Int,
        ishaLogged: Boolean,
        isActive: Boolean
    ): JSONObject = JSONObject()
        .put("date", date)
        .put("weekday", weekday)
        .put("status", status)
        .put("logged_count", logged)
        .put("on_time_count", onTime)
        .put("late_count", late)
        .put("same_day_count", sameDay)
        .put("isha_logged", ishaLogged)
        .put("is_active_prayer_day", isActive)

    @Test
    fun groupScoringConfigProvidesBackwardCompatibleDefaultsAndRoundTrips() {
        val legacyJson = JSONObject()
            .put("fajr", sampleRuleJson())
            .put("dhuhr", sampleRuleJson())
            .put("asr", sampleRuleJson())
            .put("maghrib", sampleRuleJson())
            .put("isha", sampleRuleJson())
            .put("late_points", 5)

        val parsedLegacy = GroupScoringConfig.fromJson(legacyJson)
        assertEquals(50, parsedLegacy.dayCompletionBonus)
        assertEquals(150, parsedLegacy.streakMultiplierStartPct)
        assertEquals(10, parsedLegacy.streakMultiplierStepPct)

        val customized = parsedLegacy.copy(
            dayCompletionBonus = 75,
            streakMultiplierStartPct = 130,
            streakMultiplierStepPct = 15
        )
        val roundTripped = GroupScoringConfig.fromJson(customized.toJson())
        assertEquals(75, roundTripped.dayCompletionBonus)
        assertEquals(130, roundTripped.streakMultiplierStartPct)
        assertEquals(15, roundTripped.streakMultiplierStepPct)
    }

    @Test
    fun userStreakSummaryParsesAllWeekDayStatusesAndRoundTrips() {
        val summary = UserStreakSummary.fromJson(sampleStreakJson())
        assertEquals(10, summary.activeStreak)
        assertEquals(StreakStatus.AT_RISK, summary.streakStatus)
        assertTrue(summary.streakAtRisk)
        assertEquals("2026-12-23", summary.activePrayerDate)
        assertFalse(summary.activeDayCompleted)
        assertFalse(summary.activeDayPreserved)
        assertFalse(summary.activeDayIshaLogged)
        assertEquals("2026-12-23T15:30:00Z", summary.activeDayIshaStart)
        assertEquals("2026-12-24T02:12:00Z", summary.activeDayIshaEnd)
        assertEquals(60, summary.atRiskWindowMinutes)
        assertEquals(2, summary.weekCompletedDays)
        assertEquals(1, summary.weekPreservedDays)
        assertEquals(3, summary.weekStreakDays)
        assertEquals(
            listOf(
                WeekDayStatus.BEFORE_SIGNUP,
                WeekDayStatus.COMPLETED,
                WeekDayStatus.PRESERVED,
                WeekDayStatus.AT_RISK,
                WeekDayStatus.IN_PROGRESS,
                WeekDayStatus.MISSED,
                WeekDayStatus.UPCOMING
            ),
            summary.weekDays.map { it.status }
        )

        val roundTripped = UserStreakSummary.fromJson(summary.toJson())
        assertEquals(summary, roundTripped)
    }

    @Test
    fun dailyScheduleAndStreakEndpointParseCleanlyWithAndWithoutStreak() {
        val scheduleJson = JSONObject()
            .put("location_configured", true)
            .put("date", "2026-12-23")
            .put("timezone", "Asia/Riyadh")
            .put("prayers", JSONArray())
            .put("day_completed", true)
            .put("day_preserved", false)
            .put("streak", sampleStreakJson())

        val schedule = DailySchedule.fromJson(scheduleJson)
        assertTrue(schedule.dayCompleted)
        assertFalse(schedule.dayPreserved)
        assertNotNull(schedule.streak)
        assertEquals(10, schedule.streak?.activeStreak)

        val roundTripped = DailySchedule.fromJson(schedule.toJson())
        assertEquals(schedule, roundTripped)

        // Legacy schedule JSON without streak fields
        val legacySchedule = DailySchedule.fromJson(
            JSONObject()
                .put("location_configured", true)
                .put("date", "2026-12-23")
                .put("prayers", JSONArray())
        )
        assertFalse(legacySchedule.dayCompleted)
        assertFalse(legacySchedule.dayPreserved)
        assertNull(legacySchedule.streak)

        val streakEndpointResp = UserStreakResponse.fromJson(
            JSONObject()
                .put("location_configured", true)
                .put("streak", sampleStreakJson())
        )
        assertTrue(streakEndpointResp.locationConfigured)
        assertEquals(10, streakEndpointResp.streak?.activeStreak)
    }

    @Test
    fun prayerLogMutationAndDeleteResponsesParseStreakUpdates() {
        val postJson = JSONObject()
            .put("id", "log-1")
            .put("user_id", "user-1")
            .put("prayer_date", "2026-12-23")
            .put("prayer", "isha")
            .put("prayed_at", "2026-12-23T16:00:00Z")
            .put("logged_at", "2026-12-23T16:00:05Z")
            .put("window_start", "2026-12-23T15:30:00Z")
            .put("window_end", "2026-12-24T02:12:00Z")
            .put("is_late", false)
            .put("day_completed", true)
            .put("day_preserved", false)
            .put("day_just_completed", true)
            .put("day_just_preserved", false)
            .put("streak", sampleStreakJson())

        val postResp = PrayerLogMutationResponse.fromJson(postJson)
        assertEquals("log-1", postResp.log.id)
        assertEquals(PrayerName.ISHA, postResp.log.prayer)
        assertFalse(postResp.isLate)
        assertTrue(postResp.dayCompleted)
        assertTrue(postResp.dayJustCompleted)
        assertFalse(postResp.dayJustPreserved)
        assertEquals(10, postResp.streak?.activeStreak)

        val deleteResp = DeleteLogResponse.fromJson(
            JSONObject()
                .put("ok", true)
                .put("day_completed", false)
                .put("day_preserved", false)
                .put("streak", sampleStreakJson())
        )
        assertTrue(deleteResp.ok)
        assertFalse(deleteResp.dayCompleted)
        assertEquals(10, deleteResp.streak?.activeStreak)
    }

    @Test
    fun leaderboardEntryParsesStreakFieldsAndDefaultsSafely() {
        val fullEntry = LeaderboardEntry.fromJson(
            JSONObject()
                .put("rank", 1)
                .put("user_id", "u1")
                .put("display_name", "Omar")
                .put("role", "admin")
                .put("total_points", 14250)
                .put("prayers_logged", 98)
                .put("on_time_count", 95)
                .put("late_count", 3)
                .put(
                    "per_prayer_points",
                    JSONObject()
                        .put("fajr", 2600)
                        .put("dhuhr", 2500)
                        .put("asr", 2700)
                        .put("maghrib", 2800)
                        .put("isha", 2600)
                )
                .put("active_streak", 21)
                .put("streak_status", "active")
                .put("weekly_multiplier", 1.7)
                .put("weekly_multiplier_pct", 170)
                .put("completed_days_count", 21)
                .put("day_completion_bonus_points", 1050)
        )
        assertEquals(21, fullEntry.activeStreak)
        assertEquals(StreakStatus.ACTIVE, fullEntry.streakStatus)
        assertEquals(1.7, fullEntry.weeklyMultiplier, 0.001)
        assertEquals(170, fullEntry.weeklyMultiplierPct)
        assertEquals(21, fullEntry.completedDaysCount)
        assertEquals(1050, fullEntry.dayCompletionBonusPoints)

        // Legacy payload missing streak fields
        val legacyEntry = LeaderboardEntry.fromJson(
            JSONObject()
                .put("rank", 2)
                .put("user_id", "u2")
                .put("display_name", "Zaid")
                .put("role", "member")
                .put("total_points", 500)
                .put("prayers_logged", 5)
                .put("on_time_count", 5)
                .put("late_count", 0)
                .put("per_prayer_points", JSONObject())
        )
        assertEquals(0, legacyEntry.activeStreak)
        assertEquals(StreakStatus.INACTIVE, legacyEntry.streakStatus)
        assertEquals(100, legacyEntry.weeklyMultiplierPct)
        assertEquals(0, legacyEntry.dayCompletionBonusPoints)
    }

    @Test
    fun atRiskCountdownAndCopyFocusOnlyOnUnloggedPrayers() {
        val now = Instant.parse("2026-12-24T01:30:00Z")
        val end = "2026-12-24T02:12:00Z"
        assertEquals(
            "Streak at risk · 42m left before Fajr",
            formatAtRiskCountdown(end, now, 60)
        )

        val summary = UserStreakSummary.fromJson(sampleStreakJson())
        val activeDay = summary.weekDays.first { it.isActivePrayerDay }
        val msg = buildAtRiskMessage(summary, activeDay)
        assertTrue(msg.contains("Log Isha before Fajr"))
        assertTrue(msg.contains("10-day streak"))
        assertFalse(msg.lowercase().contains("edit"))

        val multiMissingDay = StreakWeekDay(
            date = "2026-12-23",
            weekday = "Wed",
            status = WeekDayStatus.AT_RISK,
            sameDayCount = 3,
            ishaLogged = false,
            isActivePrayerDay = true
        )
        val multiMsg = buildAtRiskMessage(summary, multiMissingDay)
        assertTrue(multiMsg.contains("2 remaining prayers"))
        assertFalse(multiMsg.lowercase().contains("edit"))

        assertEquals("Sun", formatWeekdayLabel("sun"))
        assertEquals("Wed", formatWeekdayLabel("WED"))
        assertNull(formatWeekdayLabel(""))
    }
}

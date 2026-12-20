package com.salawat.app

import com.salawat.app.data.DailySchedule
import com.salawat.app.data.DecayCurve
import com.salawat.app.data.PrayerLog
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.notifications.MAX_REMINDER_MINUTES
import com.salawat.app.notifications.MIN_REMINDER_MINUTES
import com.salawat.app.notifications.clampReminderMinutes
import com.salawat.app.notifications.computeRemainingMinutes
import com.salawat.app.notifications.computeReminderTriggerMillis
import com.salawat.app.notifications.earlierTimeActionRequestCode
import com.salawat.app.notifications.formatLoggedNotificationBody
import com.salawat.app.notifications.formatLoggedNotificationTitle
import com.salawat.app.notifications.formatReminderBody
import com.salawat.app.notifications.formatReminderTitle
import com.salawat.app.notifications.planUpcomingReminders
import com.salawat.app.notifications.prayedNowActionRequestCode
import com.salawat.app.notifications.stableReminderRequestCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PrayerReminderPlannerTest {
    private val sampleRule = PrayerScoringRule(
        maxPoints = 100,
        minPoints = 20,
        graceMinutes = 15,
        curve = DecayCurve.Linear
    )

    @Test
    fun clampReminderMinutesEnforcesValidBounds() {
        assertEquals(MIN_REMINDER_MINUTES, clampReminderMinutes(0))
        assertEquals(MIN_REMINDER_MINUTES, clampReminderMinutes(-5))
        assertEquals(15, clampReminderMinutes(15))
        assertEquals(MAX_REMINDER_MINUTES, clampReminderMinutes(300))
    }

    @Test
    fun computeReminderTriggerClampsToWindowStartForShortWindows() {
        val start = Instant.parse("2026-12-19T13:30:00Z").toEpochMilli()
        val end = Instant.parse("2026-12-19T14:20:00Z").toEpochMilli() // 50m window

        assertEquals(
            Instant.parse("2026-12-19T14:05:00Z").toEpochMilli(),
            computeReminderTriggerMillis(start, end, 15)
        )
        // 120m lead time > 50m window -> clamped to windowStart
        assertEquals(start, computeReminderTriggerMillis(start, end, 120))
    }

    @Test
    fun planUpcomingRemindersSkipsLoggedAndPastTriggersAndIncludesPostMidnightIsha() {
        val yesterday = DailySchedule(
            groupId = "g1",
            date = "2026-12-18",
            timezone = "Asia/Amman",
            latePoints = 0,
            prayers = listOf(
                // Post-midnight Isha ending early on Dec 19 at 02:15Z
                PrayerScheduleItem(
                    prayer = PrayerName.ISHA,
                    windowStart = "2026-12-18T15:10:00Z",
                    windowEnd = "2026-12-19T02:15:00Z",
                    rule = sampleRule,
                    log = null
                )
            )
        )

        val today = DailySchedule(
            groupId = "g1",
            date = "2026-12-19",
            timezone = "Asia/Amman",
            latePoints = 0,
            prayers = listOf(
                // Already logged -> must be skipped
                PrayerScheduleItem(
                    prayer = PrayerName.FAJR,
                    windowStart = "2026-12-19T02:15:00Z",
                    windowEnd = "2026-12-19T03:45:00Z",
                    rule = sampleRule,
                    log = PrayerLog(
                        id = "log-fajr",
                        groupId = "g1",
                        userId = "u1",
                        prayerDate = "2026-12-19",
                        prayer = PrayerName.FAJR,
                        prayedAt = "2026-12-19T02:20:00Z",
                        loggedAt = "2026-12-19T02:20:00Z",
                        windowStart = "2026-12-19T02:15:00Z",
                        windowEnd = "2026-12-19T03:45:00Z",
                        points = 100,
                        isLate = false
                    )
                ),
                // Future unlogged -> must be planned
                PrayerScheduleItem(
                    prayer = PrayerName.DHUHR,
                    windowStart = "2026-12-19T09:30:00Z",
                    windowEnd = "2026-12-19T12:00:00Z",
                    rule = sampleRule,
                    log = null
                )
            )
        )

        val upcoming = UpcomingSchedule(
            groupId = "g1",
            groupName = "Amman Family",
            timezone = "Asia/Amman",
            days = listOf(yesterday, today)
        )

        // At 01:00Z on Dec 19, yesterday's Isha trigger (01:55Z with 20m lead) is still in the future!
        val nowMillis = Instant.parse("2026-12-19T01:00:00Z").toEpochMilli()
        val planned = planUpcomingReminders(upcoming, minutesBeforeEnd = 20, nowMillis = nowMillis)

        assertEquals(2, planned.size)
        assertEquals(PrayerName.ISHA, planned[0].prayer)
        assertEquals("2026-12-18", planned[0].prayerDate)
        assertEquals(Instant.parse("2026-12-19T01:55:00Z").toEpochMilli(), planned[0].triggerAtMillis)

        assertEquals(PrayerName.DHUHR, planned[1].prayer)
        assertEquals("2026-12-19", planned[1].prayerDate)
        assertEquals(Instant.parse("2026-12-19T11:40:00Z").toEpochMilli(), planned[1].triggerAtMillis)
    }

    @Test
    fun upcomingScheduleJsonRoundTripPreservesDaysAndLogs() {
        val original = UpcomingSchedule(
            groupId = "group-42",
            groupName = "Siblings",
            timezone = "Asia/Amman",
            days = listOf(
                DailySchedule(
                    groupId = "group-42",
                    date = "2026-12-19",
                    timezone = "Asia/Amman",
                    latePoints = 5,
                    prayers = listOf(
                        PrayerScheduleItem(
                            prayer = PrayerName.ASR,
                            windowStart = "2026-12-19T12:00:00Z",
                            windowEnd = "2026-12-19T13:30:00Z",
                            rule = sampleRule,
                            log = null
                        )
                    )
                )
            )
        )

        val decoded = UpcomingSchedule.fromJson(original.toJson())
        assertEquals(original, decoded)
    }

    @Test
    fun reminderFormattingAndRequestCodesAreStableAndAccurate() {
        val endMillis = Instant.parse("2026-12-19T12:42:00Z").toEpochMilli()
        val nowMillis = Instant.parse("2026-12-19T12:27:20Z").toEpochMilli()

        val remaining = computeRemainingMinutes(endMillis, nowMillis)
        assertEquals(15, remaining)
        assertEquals("Asr ends in 15 min", formatReminderTitle(PrayerName.ASR, remaining))

        val body = formatReminderBody(PrayerName.ASR, endMillis, "Asia/Amman")
        assertTrue(body.contains("15:42")) // 12:42Z -> 15:42 in Asia/Amman (+03:00)

        val codeA = stableReminderRequestCode("g1", "2026-12-19", PrayerName.ASR)
        val codeB = stableReminderRequestCode("g1", "2026-12-19", PrayerName.ASR)
        val codeC = stableReminderRequestCode("g1", "2026-12-19", PrayerName.MAGHRIB)
        assertEquals(codeA, codeB)
        assertNotEquals(codeA, codeC)
        assertTrue(codeA > 0)

        // Action PendingIntent request codes must be distinct from content tap and each other
        val prayedNowCode = prayedNowActionRequestCode(codeA)
        val earlierTimeCode = earlierTimeActionRequestCode(codeA)
        assertNotEquals(codeA, prayedNowCode)
        assertNotEquals(codeA, earlierTimeCode)
        assertNotEquals(prayedNowCode, earlierTimeCode)

        assertEquals("Asr logged · +88 pts", formatLoggedNotificationTitle(PrayerName.ASR, 88, false))
        assertEquals("Asr logged (late) · +0 pts", formatLoggedNotificationTitle(PrayerName.ASR, 0, true))
        val loggedBody = formatLoggedNotificationBody("2026-12-19T12:28:00Z", "Asia/Amman")
        assertTrue(loggedBody.contains("15:28"))
    }
}

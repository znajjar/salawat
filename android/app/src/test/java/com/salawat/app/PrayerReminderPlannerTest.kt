package com.salawat.app

import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.DailySchedule
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.PrayerLog
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.data.UserLocation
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
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PrayerReminderPlannerTest {
    private val sampleLocation = UserLocation(
        latitude = 31.95,
        longitude = 35.945,
        timezone = "Asia/Amman",
        calculationMethod = CalculationMethodOption.JORDAN_AWQAF,
        madhab = MadhabOption.SHAFI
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
            locationConfigured = true,
            date = "2026-12-18",
            timezone = "Asia/Amman",
            location = sampleLocation,
            prayers = listOf(
                // Post-midnight Isha ending early on Dec 19 at 02:15Z
                PrayerScheduleItem(
                    prayer = PrayerName.ISHA,
                    windowStart = "2026-12-18T15:10:00Z",
                    windowEnd = "2026-12-19T02:15:00Z",
                    log = null
                )
            )
        )

        val today = DailySchedule(
            locationConfigured = true,
            date = "2026-12-19",
            timezone = "Asia/Amman",
            location = sampleLocation,
            prayers = listOf(
                // Already logged -> must be skipped
                PrayerScheduleItem(
                    prayer = PrayerName.FAJR,
                    windowStart = "2026-12-19T02:15:00Z",
                    windowEnd = "2026-12-19T03:45:00Z",
                    log = PrayerLog(
                        id = "log-fajr",
                        userId = "u1",
                        prayerDate = "2026-12-19",
                        prayer = PrayerName.FAJR,
                        prayedAt = "2026-12-19T02:20:00Z",
                        loggedAt = "2026-12-19T02:20:00Z",
                        windowStart = "2026-12-19T02:15:00Z",
                        windowEnd = "2026-12-19T03:45:00Z",
                        isLate = false
                    )
                ),
                // Future unlogged -> must be planned
                PrayerScheduleItem(
                    prayer = PrayerName.DHUHR,
                    windowStart = "2026-12-19T09:30:00Z",
                    windowEnd = "2026-12-19T12:00:00Z",
                    log = null
                )
            )
        )

        val upcoming = UpcomingSchedule(
            locationConfigured = true,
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
    fun planUpcomingRemindersReturnsEmptyWhenLocationUnconfigured() {
        val unconfigured = UpcomingSchedule(
            locationConfigured = false,
            timezone = null,
            days = emptyList()
        )
        val nowMillis = Instant.parse("2026-12-19T01:00:00Z").toEpochMilli()
        assertTrue(planUpcomingReminders(unconfigured, minutesBeforeEnd = 15, nowMillis = nowMillis).isEmpty())
    }

    @Test
    fun planUpcomingRemindersReturnsEmptyForPureSpectatorEvenWithConfiguredSchedule() {
        val today = DailySchedule(
            locationConfigured = true,
            date = "2026-12-19",
            timezone = "Asia/Amman",
            location = sampleLocation,
            prayers = listOf(
                PrayerScheduleItem(
                    prayer = PrayerName.DHUHR,
                    windowStart = "2026-12-19T09:30:00Z",
                    windowEnd = "2026-12-19T12:00:00Z",
                    log = null
                )
            )
        )
        val upcoming = UpcomingSchedule(
            locationConfigured = true,
            timezone = "Asia/Amman",
            days = listOf(today)
        )
        val nowMillis = Instant.parse("2026-12-19T01:00:00Z").toEpochMilli()
        assertEquals(
            1,
            planUpcomingReminders(upcoming, minutesBeforeEnd = 15, nowMillis = nowMillis, isPureSpectator = false).size
        )
        assertTrue(
            planUpcomingReminders(upcoming, minutesBeforeEnd = 15, nowMillis = nowMillis, isPureSpectator = true).isEmpty()
        )
    }

    @Test
    fun upcomingScheduleJsonRoundTripPreservesDaysAndLogs() {
        val original = UpcomingSchedule(
            locationConfigured = true,
            timezone = "Asia/Amman",
            days = listOf(
                DailySchedule(
                    locationConfigured = true,
                    date = "2026-12-19",
                    timezone = "Asia/Amman",
                    location = sampleLocation,
                    prayers = listOf(
                        PrayerScheduleItem(
                            prayer = PrayerName.ASR,
                            windowStart = "2026-12-19T12:00:00Z",
                            windowEnd = "2026-12-19T13:30:00Z",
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
    fun upcomingScheduleHandlesUnconfiguredV2AndLegacyV1CachedJson() {
        val unconfiguredJson = JSONObject(
            """
            {
              "location_configured": false,
              "timezone": null,
              "days": []
            }
            """.trimIndent()
        )
        val unconfigured = UpcomingSchedule.fromJson(unconfiguredJson)
        assertFalse(unconfigured.locationConfigured)
        assertNull(unconfigured.timezone)
        assertTrue(unconfigured.days.isEmpty())

        // Legacy v1 cache from pre-refactor APK contains group_id, group_name, late_points, rule, points
        val legacyJson = JSONObject(
            """
            {
              "group_id": "g-legacy",
              "group_name": "Old Group",
              "timezone": "Asia/Amman",
              "days": [
                {
                  "group_id": "g-legacy",
                  "date": "2026-12-19",
                  "timezone": "Asia/Amman",
                  "late_points": 5,
                  "prayers": [
                    {
                      "prayer": "fajr",
                      "window_start": "2026-12-19T02:15:00Z",
                      "window_end": "2026-12-19T03:45:00Z",
                      "rule": { "max_points": 100, "min_points": 20, "grace_minutes": 15, "curve": { "type": "linear" } },
                      "log": {
                        "id": "log-1",
                        "group_id": "g-legacy",
                        "user_id": "u1",
                        "prayer_date": "2026-12-19",
                        "prayer": "fajr",
                        "prayed_at": "2026-12-19T02:20:00Z",
                        "logged_at": "2026-12-19T02:20:00Z",
                        "window_start": "2026-12-19T02:15:00Z",
                        "window_end": "2026-12-19T03:45:00Z",
                        "points": 100,
                        "is_late": false
                      }
                    }
                  ]
                }
              ]
            }
            """.trimIndent()
        )
        val parsedLegacy = UpcomingSchedule.fromJson(legacyJson)
        assertTrue(parsedLegacy.locationConfigured)
        assertEquals("Asia/Amman", parsedLegacy.timezone)
        assertEquals(1, parsedLegacy.days.size)
        assertEquals(PrayerName.FAJR, parsedLegacy.days[0].prayers[0].prayer)
        assertEquals("log-1", parsedLegacy.days[0].prayers[0].log?.id)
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

        val body12 = formatReminderBody(PrayerName.ASR, endMillis, "Asia/Amman", use24Hour = false)
        assertTrue(body12.contains("3:42 PM"))

        val codeA = stableReminderRequestCode("2026-12-19", PrayerName.ASR)
        val codeB = stableReminderRequestCode("2026-12-19", PrayerName.ASR)
        val codeC = stableReminderRequestCode("2026-12-19", PrayerName.MAGHRIB)
        assertEquals(codeA, codeB)
        assertNotEquals(codeA, codeC)
        assertTrue(codeA > 0)

        // Action PendingIntent request codes must be distinct from content tap and each other
        val prayedNowCode = prayedNowActionRequestCode(codeA)
        val earlierTimeCode = earlierTimeActionRequestCode(codeA)
        assertNotEquals(codeA, prayedNowCode)
        assertNotEquals(codeA, earlierTimeCode)
        assertNotEquals(prayedNowCode, earlierTimeCode)

        assertEquals("Asr logged", formatLoggedNotificationTitle(PrayerName.ASR, false))
        assertEquals("Asr logged (late)", formatLoggedNotificationTitle(PrayerName.ASR, true))
        val loggedBody = formatLoggedNotificationBody("2026-12-19T12:28:00Z", "Asia/Amman")
        assertTrue(loggedBody.contains("15:28"))

        val loggedBody12 = formatLoggedNotificationBody(
            "2026-12-19T12:28:00Z",
            "Asia/Amman",
            use24Hour = false
        )
        assertTrue(loggedBody12.contains("3:28 PM"))
    }
}

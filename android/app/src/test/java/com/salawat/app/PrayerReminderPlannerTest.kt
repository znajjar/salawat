package com.salawat.app

import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.DailySchedule
import com.salawat.app.data.MadhabOption
import com.salawat.app.data.PrayerLog
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.data.ReminderSettings
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.data.UserLocation
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME
import com.salawat.app.notifications.DEFAULT_ISHA_BEDTIME_ENABLED
import com.salawat.app.notifications.ISHA_BEDTIME_PRESETS
import com.salawat.app.notifications.MAX_REMINDER_MINUTES
import com.salawat.app.notifications.MIN_REMINDER_MINUTES
import com.salawat.app.notifications.REMINDER_PROGRESS_MAX
import com.salawat.app.notifications.clampReminderMinutes
import com.salawat.app.notifications.computeIshaAwareTriggerMillis
import com.salawat.app.notifications.computeNextProgressUpdateDelayMillis
import com.salawat.app.notifications.computePrayerWindowProgress
import com.salawat.app.notifications.computeRemainingMinutes
import com.salawat.app.notifications.computeReminderTriggerMillis
import com.salawat.app.notifications.computeTestReminderWindow
import com.salawat.app.notifications.dismissActionRequestCode
import com.salawat.app.notifications.earlierTimeActionRequestCode
import com.salawat.app.notifications.formatBedtimeHHMM
import com.salawat.app.notifications.formatBedtimeLabel
import com.salawat.app.notifications.formatLiveReminderBody
import com.salawat.app.notifications.formatLiveReminderTitle
import com.salawat.app.notifications.formatLoggedNotificationBody
import com.salawat.app.notifications.formatLoggedNotificationTitle
import com.salawat.app.notifications.formatPrayerWindowRange
import com.salawat.app.notifications.formatReminderBody
import com.salawat.app.notifications.formatReminderTitle
import com.salawat.app.notifications.isPrayerLoggedInUpcomingSchedule
import com.salawat.app.notifications.normalizeBedtimeHHMM
import com.salawat.app.notifications.parseBedtimeHHMM
import com.salawat.app.notifications.planUpcomingReminders
import com.salawat.app.notifications.prayedNowActionRequestCode
import com.salawat.app.notifications.progressUpdateRequestCode
import com.salawat.app.notifications.resolveIshaBedtimeMillis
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

        // At 01:00Z on Dec 19, yesterday's Isha trigger (01:55Z with 20m lead, bedtime off) is still in the future!
        val nowMillis = Instant.parse("2026-12-19T01:00:00Z").toEpochMilli()
        val planned = planUpcomingReminders(
            upcoming,
            minutesBeforeEnd = 20,
            nowMillis = nowMillis,
            ishaBedtimeEnabled = false
        )

        assertEquals(2, planned.size)
        assertEquals(PrayerName.ISHA, planned[0].prayer)
        assertEquals("2026-12-18", planned[0].prayerDate)
        assertEquals(Instant.parse("2026-12-19T01:55:00Z").toEpochMilli(), planned[0].triggerAtMillis)
        assertFalse(planned[0].usedBedtime)
        assertNull(planned[0].bedtimeLabel)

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

    @Test
    fun computePrayerWindowProgressSpansEntirePrayerPeriodAndMarksReminderZone() {
        val start = Instant.parse("2026-12-19T09:00:00Z").toEpochMilli()
        val end = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli() // 180 min window

        // 15m before end = 165 / 180 elapsed across the entire prayer window
        val atTrigger = Instant.parse("2026-12-19T11:45:00Z").toEpochMilli()
        val progress = computePrayerWindowProgress(start, end, atTrigger, minutesBeforeEnd = 15)!!
        assertEquals(REMINDER_PROGRESS_MAX, progress.max)
        assertEquals(916, progress.elapsed) // 165 * 1000 / 180 = 916
        assertEquals(91, progress.percentElapsed)
        assertEquals(15 * 60_000L, progress.remainingMillis)
        assertEquals(180 * 60_000L, progress.totalMillis)
        assertEquals(916, progress.reminderZoneStart)

        // 5m before end = 175 / 180 elapsed, still relative to full window start -> end
        val nearEnd = Instant.parse("2026-12-19T11:55:00Z").toEpochMilli()
        val nearEndProgress = computePrayerWindowProgress(start, end, nearEnd, minutesBeforeEnd = 15)!!
        assertEquals(972, nearEndProgress.elapsed)
        assertEquals(916, nearEndProgress.reminderZoneStart)

        // Clamps cleanly before start & after end; returns null for invalid bounds
        assertEquals(0, computePrayerWindowProgress(start, end, start - 60_000L)!!.elapsed)
        val afterEnd = computePrayerWindowProgress(start, end, end + 60_000L)!!
        assertEquals(REMINDER_PROGRESS_MAX, afterEnd.elapsed)
        assertEquals(0L, afterEnd.remainingMillis)
        assertNull(computePrayerWindowProgress(0L, end, atTrigger))
        assertNull(computePrayerWindowProgress(end, start, atTrigger))

        // Short window (50m) with 120m lead time clamps reminderZoneStart to 0
        val shortEnd = start + 50 * 60_000L
        val shortProgress = computePrayerWindowProgress(start, shortEnd, start + 25 * 60_000L, minutesBeforeEnd = 120)!!
        assertEquals(500, shortProgress.elapsed)
        assertEquals(0, shortProgress.reminderZoneStart)
    }

    @Test
    fun computeNextProgressUpdateDelayAdaptsToWindowDurationAndStopsNearExpiry() {
        val start = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()

        // Short 30m window (1% = 18s -> clamped to 30s)
        val shortEnd = start + 30 * 60_000L
        assertEquals(30_000L, computeNextProgressUpdateDelayMillis(start, shortEnd, start + 20 * 60_000L))

        // Medium 90m window (1% = 54s -> kept at 54s)
        val medEnd = start + 90 * 60_000L
        assertEquals(54_000L, computeNextProgressUpdateDelayMillis(start, medEnd, start + 80 * 60_000L))

        // Long 3h window (1% = 108s -> clamped to 60s)
        val longEnd = start + 180 * 60_000L
        assertEquals(60_000L, computeNextProgressUpdateDelayMillis(start, longEnd, start + 165 * 60_000L))

        // Stops scheduling when next tick would land within the final 10s
        assertNull(computeNextProgressUpdateDelayMillis(start, longEnd, longEnd - 65_000L))
        assertEquals(60_000L, computeNextProgressUpdateDelayMillis(start, longEnd, longEnd - 70_000L))
        assertNull(computeNextProgressUpdateDelayMillis(start, longEnd, longEnd - 12_000L))
    }

    @Test
    fun liveFormattingTestWindowAndRequestCodesAreDistinctAndAccurate() {
        val start = Instant.parse("2026-12-19T09:30:00Z").toEpochMilli() // 12:30 in Asia/Amman
        val end = Instant.parse("2026-12-19T12:42:00Z").toEpochMilli()   // 15:42 in Asia/Amman

        assertEquals("Asr ends at 15:42", formatLiveReminderTitle(PrayerName.ASR, end, "Asia/Amman", use24Hour = true))
        assertEquals("Asr ends at 3:42 PM", formatLiveReminderTitle(PrayerName.ASR, end, "Asia/Amman", use24Hour = false))
        assertEquals("12:30 – 15:42", formatPrayerWindowRange(start, end, "Asia/Amman", use24Hour = true))
        assertEquals("12:30 PM – 3:42 PM", formatPrayerWindowRange(start, end, "Asia/Amman", use24Hour = false))

        val bodyWithRange = formatLiveReminderBody(PrayerName.ASR, start, end, "Asia/Amman", use24Hour = true, includeWindowRange = true)
        assertTrue(bodyWithRange.startsWith("12:30 – 15:42 · "))
        val bodyWithoutRange = formatLiveReminderBody(PrayerName.ASR, start, end, "Asia/Amman", use24Hour = true, includeWindowRange = false)
        assertFalse(bodyWithoutRange.contains("12:30"))
        assertTrue(bodyWithoutRange.contains("Pray and log"))

        val now = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()
        val (testStart, testEnd) = computeTestReminderWindow(now, minutesBeforeEnd = 15)
        assertEquals(now + 15 * 60_000L, testEnd)
        assertEquals(90 * 60_000L, testEnd - testStart)
        val (testStartLong, testEndLong) = computeTestReminderWindow(now, minutesBeforeEnd = 30)
        assertEquals(now + 30 * 60_000L, testEndLong)
        assertEquals(120 * 60_000L, testEndLong - testStartLong)

        val baseId = stableReminderRequestCode("2026-12-19", PrayerName.ASR)
        val allCodes = setOf(
            baseId,
            prayedNowActionRequestCode(baseId),
            earlierTimeActionRequestCode(baseId),
            progressUpdateRequestCode(baseId),
            dismissActionRequestCode(baseId)
        )
        assertEquals(5, allCodes.size)

        val upcoming = UpcomingSchedule(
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
                            prayer = PrayerName.FAJR,
                            windowStart = "2026-12-19T02:15:00Z",
                            windowEnd = "2026-12-19T03:45:00Z",
                            log = PrayerLog(
                                id = "l1",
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
                        PrayerScheduleItem(
                            prayer = PrayerName.ASR,
                            windowStart = "2026-12-19T09:30:00Z",
                            windowEnd = "2026-12-19T12:42:00Z",
                            log = null
                        )
                    )
                )
            )
        )
        assertTrue(isPrayerLoggedInUpcomingSchedule(upcoming, "2026-12-19", PrayerName.FAJR))
        assertFalse(isPrayerLoggedInUpcomingSchedule(upcoming, "2026-12-19", PrayerName.ASR))
        assertFalse(isPrayerLoggedInUpcomingSchedule(upcoming, "2026-12-20", PrayerName.FAJR))
    }

    @Test
    fun parsesFormatsAndValidatesIshaBedtimeStringsStrictly() {
        assertEquals("22:00", DEFAULT_ISHA_BEDTIME)
        assertTrue(DEFAULT_ISHA_BEDTIME_ENABLED)
        assertEquals(listOf("21:00", "21:30", "22:00", "22:30", "23:00", "00:00"), ISHA_BEDTIME_PRESETS)

        assertEquals(22 to 0, parseBedtimeHHMM("22:00"))
        assertEquals(0 to 30, parseBedtimeHHMM("00:30"))
        assertEquals(23 to 59, parseBedtimeHHMM(" 23:59 "))
        assertNull(parseBedtimeHHMM(null))
        assertNull(parseBedtimeHHMM(""))
        assertNull(parseBedtimeHHMM("9:00"))
        assertNull(parseBedtimeHHMM("24:00"))
        assertNull(parseBedtimeHHMM("22:60"))
        assertNull(parseBedtimeHHMM("ab:cd"))

        assertEquals("22:00", formatBedtimeHHMM(22, 0))
        assertEquals("00:05", formatBedtimeHHMM(0, 5))
        assertEquals("22:00", normalizeBedtimeHHMM("invalid"))
        assertEquals("00:30", normalizeBedtimeHHMM("00:30"))

        assertEquals("22:00", formatBedtimeLabel("22:00", use24Hour = true))
        assertEquals("10:00 PM", formatBedtimeLabel("22:00", use24Hour = false))
        assertEquals("00:30", formatBedtimeLabel("00:30", use24Hour = true))
        assertEquals("12:30 AM", formatBedtimeLabel("00:30", use24Hour = false))
        assertEquals("12:00 AM", formatBedtimeLabel("00:00", use24Hour = false))
    }

    @Test
    fun resolvesEveningAndPostMidnightBedtimeAnchoredOnPrayerDate() {
        // Asia/Amman is permanently UTC+03:00
        // Evening bedtime (>= 12:00): 2026-12-19 22:00 Amman = 2026-12-19T19:00:00Z
        assertEquals(
            Instant.parse("2026-12-19T19:00:00Z").toEpochMilli(),
            resolveIshaBedtimeMillis("2026-12-19", "Asia/Amman", "22:00")
        )
        // Post-midnight bedtime (< 12:00): 2026-12-20 00:30 Amman = 2026-12-19T21:30:00Z
        assertEquals(
            Instant.parse("2026-12-19T21:30:00Z").toEpochMilli(),
            resolveIshaBedtimeMillis("2026-12-19", "Asia/Amman", "00:30")
        )
        // Midnight (00:00 < 12): 2026-12-20 00:00 Amman = 2026-12-19T21:00:00Z
        assertEquals(
            Instant.parse("2026-12-19T21:00:00Z").toEpochMilli(),
            resolveIshaBedtimeMillis("2026-12-19", "Asia/Amman", "00:00")
        )
        assertNull(resolveIshaBedtimeMillis("bad-date", "Asia/Amman", "22:00"))
        assertNull(resolveIshaBedtimeMillis("2026-12-19", "Asia/Amman", "25:00"))
    }

    @Test
    fun computeIshaAwareTriggerHandlesEveningPostMidnightClampFallbackAndDisabled() {
        // Isha in Asia/Amman (+03:00): 19:00 -> 05:00 next day
        val start = Instant.parse("2026-12-19T16:00:00Z").toEpochMilli() // 19:00 Amman
        val end = Instant.parse("2026-12-20T02:00:00Z").toEpochMilli()   // 05:00 Amman

        // 1. Default 22:00 bedtime with 15m lead fires at 21:45 Amman (18:45Z)
        val (eveningTrigger, eveningUsed) = computeIshaAwareTriggerMillis(
            prayer = PrayerName.ISHA,
            prayerDate = "2026-12-19",
            windowStartMillis = start,
            windowEndMillis = end,
            timezone = "Asia/Amman",
            minutesBeforeEnd = 15,
            ishaBedtimeEnabled = true,
            ishaBedtime = "22:00"
        )!!
        assertEquals(Instant.parse("2026-12-19T18:45:00Z").toEpochMilli(), eveningTrigger)
        assertTrue(eveningUsed)

        // 2. Post-midnight 00:30 bedtime with 15m lead fires at 00:15 Amman (21:15Z)
        val (postMidTrigger, postMidUsed) = computeIshaAwareTriggerMillis(
            prayer = PrayerName.ISHA,
            prayerDate = "2026-12-19",
            windowStartMillis = start,
            windowEndMillis = end,
            timezone = "Asia/Amman",
            minutesBeforeEnd = 15,
            ishaBedtimeEnabled = true,
            ishaBedtime = "00:30"
        )!!
        assertEquals(Instant.parse("2026-12-19T21:15:00Z").toEpochMilli(), postMidTrigger)
        assertTrue(postMidUsed)

        // 3. Bedtime before Isha start (northern summer: Isha starts 22:10, bedtime 22:00) -> clamps to windowStart
        val lateIshaStart = Instant.parse("2026-06-21T19:10:00Z").toEpochMilli() // 22:10 Amman
        val earlyFajrEnd = Instant.parse("2026-06-22T00:30:00Z").toEpochMilli()  // 03:30 Amman
        val (clampedTrigger, clampedUsed) = computeIshaAwareTriggerMillis(
            prayer = PrayerName.ISHA,
            prayerDate = "2026-06-21",
            windowStartMillis = lateIshaStart,
            windowEndMillis = earlyFajrEnd,
            timezone = "Asia/Amman",
            minutesBeforeEnd = 15,
            ishaBedtimeEnabled = true,
            ishaBedtime = "22:00"
        )!!
        assertEquals(lateIshaStart, clampedTrigger)
        assertTrue(clampedUsed)

        // 4. Bedtime after Fajr (Fajr 03:30, bedtime 04:00) -> falls back to Fajr end, usedBedtime = false
        val (fallbackTrigger, fallbackUsed) = computeIshaAwareTriggerMillis(
            prayer = PrayerName.ISHA,
            prayerDate = "2026-06-21",
            windowStartMillis = lateIshaStart,
            windowEndMillis = earlyFajrEnd,
            timezone = "Asia/Amman",
            minutesBeforeEnd = 15,
            ishaBedtimeEnabled = true,
            ishaBedtime = "04:00"
        )!!
        assertEquals(Instant.parse("2026-06-22T00:15:00Z").toEpochMilli(), fallbackTrigger)
        assertFalse(fallbackUsed)

        // 5. Disabled bedtime -> fires 15m before Fajr, usedBedtime = false
        val (disabledTrigger, disabledUsed) = computeIshaAwareTriggerMillis(
            prayer = PrayerName.ISHA,
            prayerDate = "2026-12-19",
            windowStartMillis = start,
            windowEndMillis = end,
            timezone = "Asia/Amman",
            minutesBeforeEnd = 15,
            ishaBedtimeEnabled = false,
            ishaBedtime = "22:00"
        )!!
        assertEquals(Instant.parse("2026-12-20T01:45:00Z").toEpochMilli(), disabledTrigger)
        assertFalse(disabledUsed)

        // 6. Non-Isha prayer ignores bedtime even when enabled
        val maghribStart = Instant.parse("2026-12-19T14:30:00Z").toEpochMilli()
        val maghribEnd = Instant.parse("2026-12-19T16:00:00Z").toEpochMilli()
        val (maghribTrigger, maghribUsed) = computeIshaAwareTriggerMillis(
            prayer = PrayerName.MAGHRIB,
            prayerDate = "2026-12-19",
            windowStartMillis = maghribStart,
            windowEndMillis = maghribEnd,
            timezone = "Asia/Amman",
            minutesBeforeEnd = 15,
            ishaBedtimeEnabled = true,
            ishaBedtime = "22:00"
        )!!
        assertEquals(Instant.parse("2026-12-19T15:45:00Z").toEpochMilli(), maghribTrigger)
        assertFalse(maghribUsed)
    }

    @Test
    fun planUpcomingRemindersUsesBedtimeForIshaWhileKeepingFajrWindowEndAndProgressBar() {
        // Isha 19:00 -> 05:00 Amman (10h = 600 min window)
        val ishaStartIso = "2026-12-19T16:00:00Z"
        val ishaEndIso = "2026-12-20T02:00:00Z"
        val upcoming = UpcomingSchedule(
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
                            prayer = PrayerName.MAGHRIB,
                            windowStart = "2026-12-19T14:30:00Z",
                            windowEnd = ishaStartIso,
                            log = null
                        ),
                        PrayerScheduleItem(
                            prayer = PrayerName.ISHA,
                            windowStart = ishaStartIso,
                            windowEnd = ishaEndIso,
                            log = null
                        )
                    )
                )
            )
        )

        val nowMillis = Instant.parse("2026-12-19T15:00:00Z").toEpochMilli() // 18:00 Amman
        val planned = planUpcomingReminders(
            upcoming = upcoming,
            minutesBeforeEnd = 15,
            nowMillis = nowMillis,
            ishaBedtimeEnabled = true,
            ishaBedtime = "22:00"
        )

        assertEquals(2, planned.size)
        val maghrib = planned[0]
        assertEquals(PrayerName.MAGHRIB, maghrib.prayer)
        assertFalse(maghrib.usedBedtime)
        assertNull(maghrib.bedtimeLabel)
        assertEquals(Instant.parse("2026-12-19T15:45:00Z").toEpochMilli(), maghrib.triggerAtMillis)

        val isha = planned[1]
        assertEquals(PrayerName.ISHA, isha.prayer)
        assertTrue(isha.usedBedtime)
        assertEquals("22:00", isha.bedtimeLabel)
        // Triggers 15m before 22:00 = 21:45 Amman (18:45Z)
        assertEquals(Instant.parse("2026-12-19T18:45:00Z").toEpochMilli(), isha.triggerAtMillis)
        // Countdown target STILL actual Fajr (05:00 Amman = 02:00Z)!
        assertEquals(Instant.parse(ishaEndIso).toEpochMilli(), isha.windowEndMillis)

        // Progress bar at 21:45 trigger: gold reminder zone starts right at 21:45 (165 / 600 = 275),
        // while remainingMillis counts all 7h15m (435 min) until actual Fajr!
        val progress = computePrayerWindowProgress(
            windowStartMillis = isha.windowStartMillis,
            windowEndMillis = isha.windowEndMillis,
            nowMillis = isha.triggerAtMillis,
            minutesBeforeEnd = 15,
            customTriggerMillis = isha.triggerAtMillis
        )!!
        assertEquals(REMINDER_PROGRESS_MAX, progress.max)
        assertEquals(275, progress.elapsed)
        assertEquals(275, progress.reminderZoneStart)
        assertEquals(435 * 60_000L, progress.remainingMillis)
        assertEquals(600 * 60_000L, progress.totalMillis)

        // Personal Isha bedtime notification copy (12h & 24h, API 36+ & API < 36)
        assertEquals(
            "Isha · Bedtime 10:00 PM",
            formatLiveReminderTitle(PrayerName.ISHA, isha.windowEndMillis, "Asia/Amman", use24Hour = false, ishaBedtime = "22:00")
        )
        assertEquals(
            "Isha · Bedtime 22:00",
            formatLiveReminderTitle(PrayerName.ISHA, isha.windowEndMillis, "Asia/Amman", use24Hour = true, ishaBedtime = "22:00")
        )
        assertEquals(
            "Ends at 5:00 AM · Pray before bed",
            formatLiveReminderBody(
                PrayerName.ISHA,
                isha.windowStartMillis,
                isha.windowEndMillis,
                "Asia/Amman",
                use24Hour = false,
                includeWindowRange = false,
                ishaBedtime = "22:00"
            )
        )
        assertEquals(
            "7:00 PM – 5:00 AM · Ends at 5:00 AM · Pray before bed",
            formatLiveReminderBody(
                PrayerName.ISHA,
                isha.windowStartMillis,
                isha.windowEndMillis,
                "Asia/Amman",
                use24Hour = false,
                includeWindowRange = true,
                ishaBedtime = "22:00"
            )
        )
        // Non-Isha title ignores any accidental bedtime argument
        assertEquals(
            "Maghrib ends at 7:00 PM",
            formatLiveReminderTitle(PrayerName.MAGHRIB, maghrib.windowEndMillis, "Asia/Amman", use24Hour = false, ishaBedtime = "22:00")
        )
    }

    @Test
    fun reminderSettingsFromJsonAppliesDefaultsAndValidatesBedtime() {
        val legacy = ReminderSettings.fromJson(JSONObject("""{"enabled": true, "minutes_before_end": 20}"""))
        assertTrue(legacy.enabled)
        assertEquals(20, legacy.minutesBeforeEnd)
        assertTrue(legacy.ishaBedtimeEnabled)
        assertEquals("22:00", legacy.ishaBedtime)

        val custom = ReminderSettings.fromJson(
            JSONObject("""{"enabled": true, "minutes_before_end": 10, "isha_bedtime_enabled": false, "isha_bedtime": "00:30"}""")
        )
        assertFalse(custom.ishaBedtimeEnabled)
        assertEquals("00:30", custom.ishaBedtime)

        val malformed = ReminderSettings.fromJson(
            JSONObject("""{"enabled": false, "minutes_before_end": 15, "isha_bedtime_enabled": true, "isha_bedtime": "99:99"}""")
        )
        assertEquals("22:00", malformed.ishaBedtime)
    }
}

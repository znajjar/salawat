package com.salawat.app

import com.salawat.app.data.PrayerName
import com.salawat.app.data.SpectatorAlertGroup
import com.salawat.app.data.SpectatorAlertParticipant
import com.salawat.app.data.SpectatorAlertTarget
import com.salawat.app.data.UpcomingSpectatorAlertWindow
import com.salawat.app.data.UpcomingSpectatorAlerts
import com.salawat.app.notifications.DEFAULT_REMINDER_MINUTES
import com.salawat.app.notifications.computePrayerWindowProgress
import com.salawat.app.notifications.formatSpectatorAlertBody
import com.salawat.app.notifications.formatSpectatorAlertTitle
import com.salawat.app.notifications.formatSpectatorParticipantNames
import com.salawat.app.notifications.planUpcomingSpectatorAlerts
import com.salawat.app.notifications.spectatorDismissActionRequestCode
import com.salawat.app.notifications.spectatorProgressUpdateRequestCode
import com.salawat.app.notifications.stableReminderRequestCode
import com.salawat.app.notifications.stableSpectatorAlertRequestCode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SpectatorAlertPlannerTest {

    @Test
    fun formatsCombinedParticipantNamesAndTitlesCleanly() {
        assertEquals("A participant", formatSpectatorParticipantNames(emptyList()))
        assertEquals("Ahmad", formatSpectatorParticipantNames(listOf("Ahmad")))
        assertEquals("Ahmad & Omar", formatSpectatorParticipantNames(listOf("Ahmad", "Omar")))
        assertEquals(
            "Ahmad, Omar & 1 other",
            formatSpectatorParticipantNames(listOf("Ahmad", "Omar", "Zaid"))
        )
        assertEquals(
            "Ahmad, Omar & 2 others",
            formatSpectatorParticipantNames(listOf("Ahmad", "Omar", "Zaid", "Bilal"))
        )

        assertEquals(
            "Ahmad hasn't prayed Asr",
            formatSpectatorAlertTitle(listOf("Ahmad"), PrayerName.ASR)
        )
        assertEquals(
            "Ahmad & Omar haven't prayed Asr",
            formatSpectatorAlertTitle(listOf("Ahmad", "Omar"), PrayerName.ASR)
        )
        assertEquals(
            "Ahmad, Omar & 1 other haven't prayed Fajr",
            formatSpectatorAlertTitle(listOf("Ahmad", "Omar", "Zaid"), PrayerName.FAJR)
        )
        assertEquals(
            "Ahmad, Omar & 2 others haven't prayed Isha",
            formatSpectatorAlertTitle(listOf("Ahmad", "Omar", "Zaid", "Bilal"), PrayerName.ISHA)
        )
    }

    @Test
    fun requestCodesAreStableAndNeverCollideWithPersonalReminders() {
        val endMillis = Instant.parse("2026-12-19T13:30:00Z").toEpochMilli()
        val id1 = stableSpectatorAlertRequestCode("grp-1", "2026-12-19", PrayerName.ASR, endMillis)
        val id1SameMinute = stableSpectatorAlertRequestCode(
            "grp-1",
            "2026-12-19",
            PrayerName.ASR,
            endMillis + 15_000L
        )
        val id2 = stableSpectatorAlertRequestCode("grp-2", "2026-12-19", PrayerName.ASR, endMillis)
        val personalId = stableReminderRequestCode("2026-12-19", PrayerName.ASR)

        assertEquals(id1, id1SameMinute)
        assertNotEquals(id1, id2)
        assertTrue(id1 in 5_010_000..5_909_999)
        assertTrue(personalId < 1_000_000)
        assertTrue(spectatorProgressUpdateRequestCode(id1) in 6_010_000..6_909_999)
        assertTrue(spectatorDismissActionRequestCode(id1) in 7_010_000..7_909_999)
    }

    @Test
    fun plansUpcomingSpectatorAlertsSkipsExpiredAndSortsByTrigger() {
        val nowMillis = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()
        val upcoming = UpcomingSpectatorAlerts(
            alerts = listOf(
                // Already past trigger (window ends 12:10, lead 15m -> trigger 11:55 <= 12:00) -> skipped
                UpcomingSpectatorAlertWindow(
                    groupId = "g1",
                    groupName = "Family",
                    prayerDate = "2026-12-19",
                    prayer = PrayerName.DHUHR,
                    windowStart = "2026-12-19T09:30:00Z",
                    windowEnd = "2026-12-19T12:10:00Z",
                    minutesBeforeEnd = 15,
                    timezone = "Asia/Amman",
                    participants = listOf(SpectatorAlertTarget("u1", "Ahmad"))
                ),
                // Empty participants -> skipped
                UpcomingSpectatorAlertWindow(
                    groupId = "g1",
                    groupName = "Family",
                    prayerDate = "2026-12-19",
                    prayer = PrayerName.MAGHRIB,
                    windowStart = "2026-12-19T13:30:00Z",
                    windowEnd = "2026-12-19T14:50:00Z",
                    minutesBeforeEnd = 15,
                    timezone = "Asia/Amman",
                    participants = emptyList()
                ),
                // Future Isha with bedtime disabled (ends 2026-12-20T02:00:00Z, lead 30m -> trigger 01:30Z)
                UpcomingSpectatorAlertWindow(
                    groupId = "g1",
                    groupName = "Family",
                    prayerDate = "2026-12-19",
                    prayer = PrayerName.ISHA,
                    windowStart = "2026-12-19T14:50:00Z",
                    windowEnd = "2026-12-20T02:00:00Z",
                    minutesBeforeEnd = 30,
                    timezone = "Asia/Amman",
                    participants = listOf(
                        SpectatorAlertTarget("u1", "Ahmad"),
                        SpectatorAlertTarget("u2", "Omar")
                    ),
                    ishaBedtimeEnabled = false,
                    ishaBedtime = "22:00"
                ),
                // Earlier future Asr (ends 13:30Z, lead 20m -> trigger 13:10Z)
                UpcomingSpectatorAlertWindow(
                    groupId = "g1",
                    groupName = "Family",
                    prayerDate = "2026-12-19",
                    prayer = PrayerName.ASR,
                    windowStart = "2026-12-19T12:00:00Z",
                    windowEnd = "2026-12-19T13:30:00Z",
                    minutesBeforeEnd = 20,
                    timezone = "Asia/Amman",
                    participants = listOf(
                        SpectatorAlertTarget("u1", "Ahmad"),
                        SpectatorAlertTarget("u2", "Omar")
                    )
                )
            )
        )

        // Verify JSON serialization roundtrip too
        val roundTripped = UpcomingSpectatorAlerts.fromJson(JSONObject(upcoming.toJson().toString()))
        val planned = planUpcomingSpectatorAlerts(roundTripped, nowMillis)

        assertEquals(2, planned.size)
        assertEquals(PrayerName.ASR, planned[0].prayer)
        assertEquals(Instant.parse("2026-12-19T13:10:00Z").toEpochMilli(), planned[0].triggerAtMillis)
        assertEquals(2, planned[0].participants.size)
        assertEquals(PrayerName.ISHA, planned[1].prayer)
        assertEquals(Instant.parse("2026-12-20T01:30:00Z").toEpochMilli(), planned[1].triggerAtMillis)
        assertFalse(planned[1].usedBedtime)
        assertNull(planned[1].ishaBedtimeLabel)
    }

    @Test
    fun formatsBodyInViewerTimezoneWith12hAnd24hSupport() {
        val start = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()
        val end = Instant.parse("2026-12-19T13:30:00Z").toEpochMilli()

        val body24 = formatSpectatorAlertBody(
            groupName = "Family",
            windowStartMillis = start,
            windowEndMillis = end,
            viewerTimezone = "Asia/Amman",
            use24Hour = true,
            includeWindowRange = true
        )
        assertEquals("Family · 15:00 – 16:30", body24)

        val body12Compact = formatSpectatorAlertBody(
            groupName = "Family",
            windowStartMillis = start,
            windowEndMillis = end,
            viewerTimezone = "Asia/Amman",
            use24Hour = false,
            includeWindowRange = false
        )
        assertEquals("Family · Ends at 4:30 PM", body12Compact)
        assertEquals(15, DEFAULT_REMINDER_MINUTES)
    }

    @Test
    fun plansSpectatorIshaAlertsWithBedtimePreservingFajrCountdownAndJsonRoundTrip() {
        val nowMillis = Instant.parse("2026-12-19T15:00:00Z").toEpochMilli() // 18:00 Amman
        val upcoming = UpcomingSpectatorAlerts(
            alerts = listOf(
                // Evening 22:00 bedtime (default enabled), 15m lead -> triggers at 21:45 Amman (18:45Z), Fajr 05:00 Amman (02:00Z)
                UpcomingSpectatorAlertWindow(
                    groupId = "g-evening",
                    groupName = "Family",
                    prayerDate = "2026-12-19",
                    prayer = PrayerName.ISHA,
                    windowStart = "2026-12-19T16:00:00Z",
                    windowEnd = "2026-12-20T02:00:00Z",
                    minutesBeforeEnd = 15,
                    timezone = "Asia/Amman",
                    participants = listOf(
                        SpectatorAlertTarget("u1", "Ahmad"),
                        SpectatorAlertTarget("u2", "Omar")
                    ),
                    ishaBedtimeEnabled = true,
                    ishaBedtime = "22:00"
                ),
                // Post-midnight 00:30 bedtime, 20m lead -> triggers at 00:10 Amman (21:10Z)
                UpcomingSpectatorAlertWindow(
                    groupId = "g-late",
                    groupName = "Friends",
                    prayerDate = "2026-12-19",
                    prayer = PrayerName.ISHA,
                    windowStart = "2026-12-19T16:00:00Z",
                    windowEnd = "2026-12-20T02:00:00Z",
                    minutesBeforeEnd = 20,
                    timezone = "Asia/Amman",
                    participants = listOf(SpectatorAlertTarget("u3", "Zaid")),
                    ishaBedtimeEnabled = true,
                    ishaBedtime = "00:30"
                ),
                // Bedtime after Fajr (Fajr 05:00, bedtime 05:30) -> falls back to Fajr - 15m (01:45Z)
                UpcomingSpectatorAlertWindow(
                    groupId = "g-after-fajr",
                    groupName = "Night Owls",
                    prayerDate = "2026-12-19",
                    prayer = PrayerName.ISHA,
                    windowStart = "2026-12-19T16:00:00Z",
                    windowEnd = "2026-12-20T02:00:00Z",
                    minutesBeforeEnd = 15,
                    timezone = "Asia/Amman",
                    participants = listOf(SpectatorAlertTarget("u4", "Bilal")),
                    ishaBedtimeEnabled = true,
                    ishaBedtime = "05:30"
                )
            )
        )

        val roundTripped = UpcomingSpectatorAlerts.fromJson(JSONObject(upcoming.toJson().toString()))
        assertEquals(upcoming, roundTripped)

        val planned = planUpcomingSpectatorAlerts(roundTripped, nowMillis)
        assertEquals(3, planned.size)

        // 1. Evening bedtime alert
        val evening = planned[0]
        assertEquals("g-evening", evening.groupId)
        assertTrue(evening.usedBedtime)
        assertEquals("22:00", evening.ishaBedtimeLabel)
        assertEquals(Instant.parse("2026-12-19T18:45:00Z").toEpochMilli(), evening.triggerAtMillis)
        assertEquals(Instant.parse("2026-12-20T02:00:00Z").toEpochMilli(), evening.windowEndMillis)

        // Progress bar starts gold zone right at 21:45 while remaining counts to 05:00 Fajr
        val progress = computePrayerWindowProgress(
            windowStartMillis = evening.windowStartMillis,
            windowEndMillis = evening.windowEndMillis,
            nowMillis = evening.triggerAtMillis,
            minutesBeforeEnd = evening.minutesBeforeEnd,
            customTriggerMillis = evening.triggerAtMillis
        )!!
        assertEquals(275, progress.reminderZoneStart)
        assertEquals(435 * 60_000L, progress.remainingMillis)

        // 2. Post-midnight bedtime alert
        val postMid = planned[1]
        assertEquals("g-late", postMid.groupId)
        assertTrue(postMid.usedBedtime)
        assertEquals("00:30", postMid.ishaBedtimeLabel)
        assertEquals(Instant.parse("2026-12-19T21:10:00Z").toEpochMilli(), postMid.triggerAtMillis)

        // 3. Bedtime after Fajr falls back cleanly
        val afterFajr = planned[2]
        assertEquals("g-after-fajr", afterFajr.groupId)
        assertFalse(afterFajr.usedBedtime)
        assertNull(afterFajr.ishaBedtimeLabel)
        assertEquals(Instant.parse("2026-12-20T01:45:00Z").toEpochMilli(), afterFajr.triggerAtMillis)

        // Spectator Isha notification copy keeps combined title and includes bedtime in body
        assertEquals(
            "Ahmad & Omar haven't prayed Isha",
            formatSpectatorAlertTitle(listOf("Ahmad", "Omar"), PrayerName.ISHA)
        )
        assertEquals(
            "Family · Bedtime 10:00 PM · Ends at 5:00 AM",
            formatSpectatorAlertBody(
                groupName = "Family",
                windowStartMillis = evening.windowStartMillis,
                windowEndMillis = evening.windowEndMillis,
                viewerTimezone = "Asia/Amman",
                use24Hour = false,
                includeWindowRange = false,
                ishaBedtime = "22:00"
            )
        )
        assertEquals(
            "Family · Bedtime 10:00 PM · 7:00 PM – 5:00 AM",
            formatSpectatorAlertBody(
                groupName = "Family",
                windowStartMillis = evening.windowStartMillis,
                windowEndMillis = evening.windowEndMillis,
                viewerTimezone = "Asia/Amman",
                use24Hour = false,
                includeWindowRange = true,
                ishaBedtime = "22:00"
            )
        )
        assertEquals(
            "Family · Bedtime 22:00 · 19:00 – 05:00",
            formatSpectatorAlertBody(
                groupName = "Family",
                windowStartMillis = evening.windowStartMillis,
                windowEndMillis = evening.windowEndMillis,
                viewerTimezone = "Asia/Amman",
                use24Hour = true,
                includeWindowRange = true,
                ishaBedtime = "22:00"
            )
        )
    }

    @Test
    fun spectatorAlertGroupJsonRoundTripAndDefaultsPreserveBedtimeFields() {
        val group = SpectatorAlertGroup(
            groupId = "g1",
            groupName = "Family",
            groupTimezone = "Asia/Amman",
            enabled = true,
            minutesBeforeEnd = 20,
            participants = listOf(
                SpectatorAlertParticipant(userId = "u1", displayName = "Ahmad", locationConfigured = true, watched = true)
            ),
            ishaBedtimeEnabled = false,
            ishaBedtime = "23:15"
        )
        val decoded = SpectatorAlertGroup.fromJson(JSONObject(group.toJson().toString()))
        assertEquals(group, decoded)

        // Missing bedtime fields default to enabled = true, time = "22:00"
        val legacyJson = JSONObject(
            """
            {
              "group_id": "g2",
              "group_name": "Legacy",
              "group_timezone": "UTC",
              "enabled": true,
              "minutes_before_end": 15,
              "participants": []
            }
            """.trimIndent()
        )
        val legacyGroup = SpectatorAlertGroup.fromJson(legacyJson)
        assertTrue(legacyGroup.ishaBedtimeEnabled)
        assertEquals("22:00", legacyGroup.ishaBedtime)
    }
}

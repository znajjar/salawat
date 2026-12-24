package com.salawat.app

import com.salawat.app.data.DailySchedule
import com.salawat.app.data.PrayerLog
import com.salawat.app.data.PrayerName
import com.salawat.app.data.PrayerScheduleItem
import com.salawat.app.data.UpcomingSchedule
import com.salawat.app.widget.PrayerWidgetConfig
import com.salawat.app.widget.PrayerWidgetStateResolver
import com.salawat.app.widget.WidgetAccent
import com.salawat.app.widget.WidgetCornerStyle
import com.salawat.app.widget.WidgetTextSize
import com.salawat.app.widget.WidgetTheme
import com.salawat.app.widget.WidgetTimeFormat
import com.salawat.app.widget.resolveWidgetPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PrayerWidgetTest {

    private fun sampleUpcoming(fajrLogged: Boolean = true): UpcomingSchedule {
        val fajrLog = if (fajrLogged) {
            PrayerLog(
                id = "log-1",
                userId = "u1",
                prayerDate = "2026-12-20",
                prayer = PrayerName.FAJR,
                prayedAt = "2026-12-20T04:55:00Z",
                loggedAt = "2026-12-20T04:55:00Z",
                windowStart = "2026-12-20T04:45:00Z",
                windowEnd = "2026-12-20T06:20:00Z",
                isLate = false
            )
        } else {
            null
        }

        // Europe/Warsaw (+01:00 in winter):
        // Fajr 05:45-07:20, Dhuhr 11:34-13:20, Asr 13:20-15:25, Maghrib 15:25-17:10, Isha 17:10-next 05:45
        val day = DailySchedule(
            locationConfigured = true,
            date = "2026-12-20",
            timezone = "Europe/Warsaw",
            location = null,
            prayers = listOf(
                PrayerScheduleItem(PrayerName.FAJR, "2026-12-20T04:45:00Z", "2026-12-20T06:20:00Z", fajrLog),
                PrayerScheduleItem(PrayerName.DHUHR, "2026-12-20T10:34:00Z", "2026-12-20T12:20:00Z", null),
                PrayerScheduleItem(PrayerName.ASR, "2026-12-20T12:20:00Z", "2026-12-20T14:25:00Z", null),
                PrayerScheduleItem(PrayerName.MAGHRIB, "2026-12-20T14:25:00Z", "2026-12-20T16:10:00Z", null),
                PrayerScheduleItem(PrayerName.ISHA, "2026-12-20T16:10:00Z", "2026-12-21T04:45:00Z", null)
            )
        )
        return UpcomingSchedule(
            locationConfigured = true,
            timezone = "Europe/Warsaw",
            days = listOf(day)
        )
    }

    @Test
    fun configRoundTripsJsonAndClampsOpacity() {
        val original = PrayerWidgetConfig(
            theme = WidgetTheme.EMERALD,
            accent = WidgetAccent.GOLD,
            timeFormat = WidgetTimeFormat.H12,
            textSize = WidgetTextSize.LARGE,
            cornerStyle = WidgetCornerStyle.PILL,
            backgroundOpacityPercent = 140,
            highlightActivePrayer = false,
            showLoggedStatus = true,
            compactLabels = true
        )
        val parsed = PrayerWidgetConfig.fromJson(original.toJson())
        assertEquals(WidgetTheme.EMERALD, parsed.theme)
        assertEquals(WidgetAccent.GOLD, parsed.accent)
        assertEquals(WidgetTimeFormat.H12, parsed.timeFormat)
        assertEquals(WidgetTextSize.LARGE, parsed.textSize)
        assertEquals(WidgetCornerStyle.PILL, parsed.cornerStyle)
        assertEquals(100, parsed.backgroundOpacityPercent)
        assertFalse(parsed.highlightActivePrayer)
        assertTrue(parsed.showLoggedStatus)
        assertTrue(parsed.compactLabels)
    }

    @Test
    fun highlightsActivePrayerAndShowsLoggedCheckmark() {
        val now = Instant.parse("2026-12-20T11:00:00Z").toEpochMilli() // 12:00 Warsaw (during Dhuhr)
        val model = PrayerWidgetStateResolver.resolve(
            upcoming = sampleUpcoming(fajrLogged = true),
            config = PrayerWidgetConfig(
                timeFormat = WidgetTimeFormat.H24,
                highlightActivePrayer = true,
                showLoggedStatus = true
            ),
            nowMillis = now,
            isSignedIn = true
        )

        assertNull(model.emptyMessage)
        assertFalse(model.needsNetworkRefresh)
        assertEquals(5, model.slots.size)
        assertEquals("Fajr ✓", model.slots[0].label)
        assertEquals("05:45", model.slots[0].formattedTime)
        assertFalse(model.slots[0].isHighlighted)

        assertEquals("Dhuhr", model.slots[1].label)
        assertEquals("11:34", model.slots[1].formattedTime)
        assertTrue(model.slots[1].isHighlighted)

        // Next transition is Dhuhr end / Asr start at 12:20Z
        assertEquals(Instant.parse("2026-12-20T12:20:00Z").toEpochMilli(), model.nextRefreshAtMillis)
    }

    @Test
    fun highlightsNextPrayerDuringPostSunriseGapAndFormats12HourCompact() {
        val now = Instant.parse("2026-12-20T08:00:00Z").toEpochMilli() // 09:00 Warsaw (after Sunrise, before Dhuhr)
        val model = PrayerWidgetStateResolver.resolve(
            upcoming = sampleUpcoming(fajrLogged = false),
            config = PrayerWidgetConfig(
                timeFormat = WidgetTimeFormat.H12,
                compactLabels = true,
                showLoggedStatus = false
            ),
            nowMillis = now,
            isSignedIn = true
        )

        assertEquals("Fajr", model.slots[0].label)
        assertEquals("5:45a", model.slots[0].formattedTime)
        assertEquals("Dhr", model.slots[1].label)
        assertEquals("11:34a", model.slots[1].formattedTime)
        assertTrue(model.slots[1].isHighlighted)
        assertEquals("Mgh", model.slots[3].label)
        assertEquals("3:25p", model.slots[3].formattedTime)
    }

    @Test
    fun handlesSignedOutEmptyCacheAndUnconfiguredLocationStates() {
        val signedOut = PrayerWidgetStateResolver.resolve(
            upcoming = sampleUpcoming(),
            config = PrayerWidgetConfig(),
            nowMillis = Instant.parse("2026-12-20T11:00:00Z").toEpochMilli(),
            isSignedIn = false
        )
        assertNotNull(signedOut.emptyMessage)
        assertFalse(signedOut.needsNetworkRefresh)

        val emptyCache = PrayerWidgetStateResolver.resolve(
            upcoming = null,
            config = PrayerWidgetConfig(),
            nowMillis = Instant.parse("2026-12-20T11:00:00Z").toEpochMilli(),
            isSignedIn = true
        )
        assertNotNull(emptyCache.emptyMessage)
        assertTrue(emptyCache.needsNetworkRefresh)

        val unconfigured = PrayerWidgetStateResolver.resolve(
            upcoming = UpcomingSchedule(locationConfigured = false, timezone = null, days = emptyList()),
            config = PrayerWidgetConfig(),
            nowMillis = Instant.parse("2026-12-20T11:00:00Z").toEpochMilli(),
            isSignedIn = true
        )
        assertEquals("Tap to set your prayer location", unconfigured.emptyMessage)
        assertFalse(unconfigured.needsNetworkRefresh)
    }

    @Test
    fun paletteResolvesSystemLightDarkAndTransparentOpacity() {
        val sysLight = resolveWidgetPalette(PrayerWidgetConfig(theme = WidgetTheme.SYSTEM), isSystemDark = false)
        val sysDark = resolveWidgetPalette(PrayerWidgetConfig(theme = WidgetTheme.SYSTEM), isSystemDark = true)
        assertFalse(sysLight.isDarkSurface)
        assertTrue(sysDark.isDarkSurface)

        val clear = resolveWidgetPalette(
            PrayerWidgetConfig(theme = WidgetTheme.TRANSPARENT_LIGHT, backgroundOpacityPercent = 0),
            isSystemDark = false
        )
        assertTrue(clear.isDarkSurface)
        assertEquals(0, clear.backgroundAlpha)
    }

    @Test
    fun autoWidgetTimeFormatFollowsDefaultSettingAndParsesAliases() {
        assertEquals(WidgetTimeFormat.SYSTEM, PrayerWidgetConfig().timeFormat)
        assertEquals(WidgetTimeFormat.SYSTEM, WidgetTimeFormat.fromKey(null))
        assertEquals(WidgetTimeFormat.SYSTEM, WidgetTimeFormat.fromKey("auto"))
        assertEquals(WidgetTimeFormat.SYSTEM, WidgetTimeFormat.fromKey("system"))
        assertEquals(WidgetTimeFormat.H12, WidgetTimeFormat.fromKey("12h"))
        assertEquals(WidgetTimeFormat.H24, WidgetTimeFormat.fromKey("24h"))

        val now = Instant.parse("2026-12-20T11:00:00Z").toEpochMilli()
        val model12 = PrayerWidgetStateResolver.resolve(
            upcoming = sampleUpcoming(fajrLogged = false),
            config = PrayerWidgetConfig(timeFormat = WidgetTimeFormat.SYSTEM),
            nowMillis = now,
            isSignedIn = true,
            defaultIs24Hour = false
        )
        assertEquals("5:45a", model12.slots[0].formattedTime)
        assertEquals("3:25p", model12.slots[3].formattedTime)

        val model24 = PrayerWidgetStateResolver.resolve(
            upcoming = sampleUpcoming(fajrLogged = false),
            config = PrayerWidgetConfig(timeFormat = WidgetTimeFormat.SYSTEM),
            nowMillis = now,
            isSignedIn = true,
            defaultIs24Hour = true
        )
        assertEquals("05:45", model24.slots[0].formattedTime)
        assertEquals("15:25", model24.slots[3].formattedTime)
    }

    @Test
    fun pureSpectatorModeShowsCalmMessageWithoutNetworkPollingEvenWithCachedSchedule() {
        val now = Instant.parse("2026-12-20T11:00:00Z").toEpochMilli()
        val model = PrayerWidgetStateResolver.resolve(
            upcoming = sampleUpcoming(fajrLogged = true),
            config = PrayerWidgetConfig(),
            nowMillis = now,
            isSignedIn = true,
            isPureSpectator = true
        )
        assertTrue(model.slots.isEmpty())
        assertEquals("Spectator mode \u2014 tap to view your group", model.emptyMessage)
        assertFalse(model.needsNetworkRefresh)
        assertNull(model.nextRefreshAtMillis)
    }
}

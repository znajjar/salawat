package com.salawat.app

import com.salawat.app.data.TimeFormatMode
import com.salawat.app.util.formatEpochMillisTime
import com.salawat.app.util.formatInstantTime
import com.salawat.app.util.formatTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class TimeFormatModeTest {
    @Test
    fun defaultsToSystemWhenStorageMissingOrUnknown() {
        assertEquals(TimeFormatMode.SYSTEM, TimeFormatMode.fromStorage(null))
        assertEquals(TimeFormatMode.SYSTEM, TimeFormatMode.fromStorage(""))
        assertEquals(TimeFormatMode.SYSTEM, TimeFormatMode.fromStorage("   "))
        assertEquals(TimeFormatMode.SYSTEM, TimeFormatMode.fromStorage("unexpected"))
    }

    @Test
    fun parsesStoredValuesCaseInsensitively() {
        assertEquals(TimeFormatMode.SYSTEM, TimeFormatMode.fromStorage("system"))
        assertEquals(TimeFormatMode.H12, TimeFormatMode.fromStorage("12h"))
        assertEquals(TimeFormatMode.H24, TimeFormatMode.fromStorage("24H"))
        assertEquals(TimeFormatMode.H12, TimeFormatMode.fromStorage("  12H  "))
    }

    @Test
    fun resolves24HourPreferenceAgainstSystemSetting() {
        assertFalse(TimeFormatMode.SYSTEM.is24Hour(systemIs24Hour = false))
        assertTrue(TimeFormatMode.SYSTEM.is24Hour(systemIs24Hour = true))

        assertFalse(TimeFormatMode.H12.is24Hour(systemIs24Hour = false))
        assertFalse(TimeFormatMode.H12.is24Hour(systemIs24Hour = true))

        assertTrue(TimeFormatMode.H24.is24Hour(systemIs24Hour = false))
        assertTrue(TimeFormatMode.H24.is24Hour(systemIs24Hour = true))
    }

    @Test
    fun formats24HourAnd12HourTimesIncludingMidnightAndNoon() {
        assertEquals("00:05", formatTime(0, 5, use24Hour = true))
        assertEquals("12:05 AM", formatTime(0, 5, use24Hour = false))

        assertEquals("05:42", formatTime(5, 42, use24Hour = true))
        assertEquals("5:42 AM", formatTime(5, 42, use24Hour = false))

        assertEquals("12:00", formatTime(12, 0, use24Hour = true))
        assertEquals("12:00 PM", formatTime(12, 0, use24Hour = false))

        assertEquals("15:24", formatTime(15, 24, use24Hour = true))
        assertEquals("3:24 PM", formatTime(15, 24, use24Hour = false))

        assertEquals("23:59", formatTime(23, 59, use24Hour = true))
        assertEquals("11:59 PM", formatTime(23, 59, use24Hour = false))
    }

    @Test
    fun formatsIsoAndEpochTimesInTargetTimezone() {
        val amman = ZoneId.of("Asia/Amman")
        val iso = "2026-12-19T12:42:00Z" // 15:42 in Asia/Amman (+03:00)
        assertEquals("15:42", formatInstantTime(iso, amman, use24Hour = true))
        assertEquals("3:42 PM", formatInstantTime(iso, amman, use24Hour = false))

        val epochMs = Instant.parse(iso).toEpochMilli()
        assertEquals("15:42", formatEpochMillisTime(epochMs, amman, use24Hour = true))
        assertEquals("3:42 PM", formatEpochMillisTime(epochMs, amman, use24Hour = false))

        assertEquals("not-an-iso", formatInstantTime("not-an-iso", amman, use24Hour = false))
    }
}

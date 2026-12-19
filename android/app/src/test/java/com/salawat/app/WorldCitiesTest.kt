package com.salawat.app

import com.salawat.app.data.CalculationMethodOption
import com.salawat.app.data.WorldCities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldCitiesTest {
    @Test
    fun directoryContainsExtensiveCitiesIncludingAmmanAndWarsaw() {
        assertTrue(WorldCities.ALL.size >= 130)

        val amman = WorldCities.filter("amman").firstOrNull { it.id == "amman" }
        assertNotNull(amman)
        assertEquals("Jordan", amman?.country)
        assertEquals("Asia/Amman", amman?.timezone)
        assertEquals(CalculationMethodOption.JORDAN_AWQAF, amman?.suggestedMethod)

        val warsaw = WorldCities.filter("warsaw").firstOrNull { it.id == "warsaw" }
        assertNotNull(warsaw)
        assertEquals("Poland", warsaw?.country)
        assertEquals("Europe/Warsaw", warsaw?.timezone)
        assertEquals(CalculationMethodOption.MUSLIM_WORLD_LEAGUE, warsaw?.suggestedMethod)
    }

    @Test
    fun filterMatchesByCountryAndTimezone() {
        val jordanCities = WorldCities.filter("jordan")
        assertTrue(jordanCities.any { it.id == "amman" })
        assertTrue(jordanCities.any { it.id == "irbid" })
        assertTrue(jordanCities.any { it.id == "aqaba" })

        val warsawByTz = WorldCities.filter("Europe/Warsaw")
        assertTrue(warsawByTz.any { it.id == "warsaw" })
    }

    @Test
    fun findMatchingResolvesSavedCoordinates() {
        val matched = WorldCities.findMatching(31.9539, 35.9106, "Asia/Amman")
        assertEquals("amman", matched?.id)

        val matchedWarsaw = WorldCities.findMatching(52.2297, 21.0122, "Europe/Warsaw")
        assertEquals("warsaw", matchedWarsaw?.id)
    }

    @Test
    fun availableTimezonesIncludesAmmanAndWarsawWithoutEtc() {
        val zones = WorldCities.availableTimezones()
        assertTrue(zones.contains("Asia/Amman"))
        assertTrue(zones.contains("Europe/Warsaw"))
        assertTrue(zones.none { it.startsWith("Etc/") })
    }
}

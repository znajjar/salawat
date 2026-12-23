package com.salawat.app

import com.salawat.app.data.DecayCurve
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.ScoreStep
import com.salawat.app.data.applyMultiplierPoints
import com.salawat.app.data.formatMultiplierInput
import com.salawat.app.data.formatMultiplierPct
import com.salawat.app.data.parseMultiplierToPct
import com.salawat.app.data.previewPoints
import com.salawat.app.data.weeklyMultiplierPctForPriorDays
import com.salawat.app.data.weeklyMultiplierSchedulePct
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScoringPreviewTest {
    @Test
    fun linearPreviewRespectsGraceAndEnd() {
        val rule = PrayerScoringRule(
            maxPoints = 100,
            minPoints = 20,
            graceMinutes = 15,
            curve = DecayCurve.Linear
        )
        assertEquals(100, previewPoints(rule, 75, 0))
        assertEquals(100, previewPoints(rule, 75, 15))
        assertEquals(60, previewPoints(rule, 75, 45))
        assertEquals(20, previewPoints(rule, 75, 75))
    }

    @Test
    fun steppedPreviewPicksFirstMatchingTier() {
        val rule = PrayerScoringRule(
            maxPoints = 150,
            minPoints = 10,
            graceMinutes = 0,
            curve = DecayCurve.Stepped(
                listOf(
                    ScoreStep(withinMinutes = 15, points = 150),
                    ScoreStep(withinMinutes = 45, points = 80)
                )
            )
        )
        assertEquals(150, previewPoints(rule, 90, 10))
        assertEquals(80, previewPoints(rule, 90, 30))
        assertEquals(10, previewPoints(rule, 90, 70))
    }

    @Test
    fun weeklyMultiplierDefaultCurveMatchesSunToSatSchedule() {
        assertEquals(
            listOf(100, 150, 160, 170, 180, 190, 200),
            weeklyMultiplierSchedulePct(startPct = 150, stepPct = 10)
        )
        assertEquals(100, weeklyMultiplierPctForPriorDays(0, 150, 10))
        assertEquals(150, weeklyMultiplierPctForPriorDays(1, 150, 10))
        assertEquals(200, weeklyMultiplierPctForPriorDays(6, 150, 10))
    }

    @Test
    fun weeklyMultiplierCustomAndDisabledSchedulesWork() {
        assertEquals(
            listOf(100, 125, 150, 175, 200, 225, 250),
            weeklyMultiplierSchedulePct(startPct = 125, stepPct = 25)
        )
        assertEquals(
            listOf(100, 100, 100, 100, 100, 100, 100),
            weeklyMultiplierSchedulePct(startPct = 100, stepPct = 0)
        )
    }

    @Test
    fun multiplierFormattingParsingAndPointApplication() {
        assertEquals("1.0×", formatMultiplierPct(100))
        assertEquals("1.5×", formatMultiplierPct(150))
        assertEquals("1.7×", formatMultiplierPct(170))
        assertEquals("2.0×", formatMultiplierPct(200))
        assertEquals("1.25×", formatMultiplierPct(125))
        assertEquals("1.05×", formatMultiplierPct(105))

        assertEquals("1.5", formatMultiplierInput(150))
        assertEquals("0.1", formatMultiplierInput(10))
        assertEquals("1.25", formatMultiplierInput(125))

        assertEquals(150, parseMultiplierToPct("1.5"))
        assertEquals(150, parseMultiplierToPct("1,5×"))
        assertEquals(10, parseMultiplierToPct("0.1"))
        assertEquals(125, parseMultiplierToPct("1.25x"))
        assertNull(parseMultiplierToPct(""))
        assertNull(parseMultiplierToPct("-0.5"))
        assertNull(parseMultiplierToPct("abc"))

        assertEquals(100, applyMultiplierPoints(100, 100))
        assertEquals(150, applyMultiplierPoints(100, 150))
        assertEquals(170, applyMultiplierPoints(100, 170))
        assertEquals(125, applyMultiplierPoints(100, 125))
        assertEquals(0, applyMultiplierPoints(0, 170))
    }
}

package com.salawat.app

import com.salawat.app.data.DecayCurve
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.data.ScoreStep
import com.salawat.app.data.previewPoints
import org.junit.Assert.assertEquals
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
}

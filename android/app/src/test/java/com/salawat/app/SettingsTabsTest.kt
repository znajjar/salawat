package com.salawat.app

import com.salawat.app.data.DecayCurve
import com.salawat.app.data.GroupDetail
import com.salawat.app.data.GroupScoringConfig
import com.salawat.app.data.PrayerScoringRule
import com.salawat.app.ui.MainTab
import com.salawat.app.ui.screens.GroupSettingsTab
import com.salawat.app.ui.screens.visibleGroupSettingsTabs
import com.salawat.app.util.visibleMainTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTabsTest {
    @Test
    fun adminSeesGroupAndAdminTabs() {
        assertEquals(
            listOf(GroupSettingsTab.GROUP, GroupSettingsTab.ADMIN),
            visibleGroupSettingsTabs(isAdmin = true)
        )
    }

    @Test
    fun nonAdminOnlySeesGroupSectionWithoutAdminTab() {
        assertEquals(
            listOf(GroupSettingsTab.GROUP),
            visibleGroupSettingsTabs(isAdmin = false)
        )
    }

    @Test
    fun spectatorSeesOnlyGroupTabAndPureSpectatorMainNavExposesTwoTabs() {
        val rule = PrayerScoringRule(100, 20, 15, DecayCurve.Linear)
        val scoring = GroupScoringConfig(rule, rule, rule, rule, rule, 0)
        val spectatorGroup = GroupDetail(
            id = "g1",
            name = "Family",
            timezone = "Asia/Amman",
            scoringConfig = scoring,
            myRole = "spectator",
            members = emptyList()
        )
        assertTrue(spectatorGroup.isSpectator)
        assertFalse(spectatorGroup.isAdmin)
        assertEquals(
            listOf(GroupSettingsTab.GROUP),
            visibleGroupSettingsTabs(isAdmin = spectatorGroup.isAdmin)
        )
        assertEquals(
            listOf(MainTab.LEADERBOARD, MainTab.SETTINGS),
            visibleMainTabs(isPureSpectator = true)
        )
        assertEquals(
            listOf(MainTab.TODAY, MainTab.LEADERBOARD, MainTab.SETTINGS),
            visibleMainTabs(isPureSpectator = false)
        )
    }
}

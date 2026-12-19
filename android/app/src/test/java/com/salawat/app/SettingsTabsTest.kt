package com.salawat.app

import com.salawat.app.ui.screens.SettingsTab
import com.salawat.app.ui.screens.visibleSettingsTabs
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsTabsTest {
    @Test
    fun adminSeesAllThreeSettingsTabs() {
        assertEquals(
            listOf(SettingsTab.GROUP, SettingsTab.ADMIN, SettingsTab.APP),
            visibleSettingsTabs(isAdmin = true)
        )
    }

    @Test
    fun nonAdminOnlySeesGroupAndAppTabs() {
        assertEquals(
            listOf(SettingsTab.GROUP, SettingsTab.APP),
            visibleSettingsTabs(isAdmin = false)
        )
    }
}

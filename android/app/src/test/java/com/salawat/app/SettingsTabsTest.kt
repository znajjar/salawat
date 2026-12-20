package com.salawat.app

import com.salawat.app.ui.screens.GroupSettingsTab
import com.salawat.app.ui.screens.visibleGroupSettingsTabs
import org.junit.Assert.assertEquals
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
}

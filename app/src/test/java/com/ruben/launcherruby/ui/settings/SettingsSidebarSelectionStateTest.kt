package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSidebarSelectionStateTest {

    @Test
    fun settingsSectionExposesExactlySixDistinctSidebarEntries() {
        assertEquals(6, SettingsSection.entries.size)
        assertEquals(6, SettingsSection.entries.map { it.key }.distinct().size)
    }

    @Test
    fun firstSelectionChangesState() {
        val state = SettingsSidebarSelectionState()

        assertTrue(state.select(SettingsSection.APPEARANCE))
    }

    @Test
    fun repeatedSelectionIsANoOp() {
        val state = SettingsSidebarSelectionState()
        state.select(SettingsSection.SYSTEM)

        assertFalse(state.select(SettingsSection.SYSTEM))
    }

    @Test
    fun selectingAnotherSectionChangesState() {
        val state = SettingsSidebarSelectionState()
        state.select(SettingsSection.USER)

        assertTrue(state.select(SettingsSection.ADVANCED))
    }
}

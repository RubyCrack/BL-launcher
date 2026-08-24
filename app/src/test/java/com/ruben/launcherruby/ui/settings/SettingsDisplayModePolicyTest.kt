package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDisplayModePolicyTest {
    @Test
    fun selectedNightModeKeepsEveryKnownStoredValue() {
        listOf("auto", "gps", "on", "off").forEach { mode ->
            assertEquals(mode, SettingsDisplayModePolicy.selectedNightMode(mode))
        }
    }

    @Test
    fun selectedNightModeReturnsNoSelectionForUnknownStoredValue() {
        assertNull(SettingsDisplayModePolicy.selectedNightMode("schedule"))
    }

    @Test
    fun onlyExactDynamicLedModeUsesDynamicControls() {
        assertTrue(SettingsDisplayModePolicy.isDynamicLedMode("dynamic"))
        assertFalse(SettingsDisplayModePolicy.isDynamicLedMode("Dynamic"))
        assertFalse(SettingsDisplayModePolicy.isDynamicLedMode("static"))
        assertFalse(SettingsDisplayModePolicy.isDynamicLedMode("unsupported"))
    }
}

package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsMemoryOptimizerStateTest {
    @Test fun invalidStoredValueRendersOneHour() {
        val state = SettingsMemoryOptimizerState(current = { "broken" }, persist = {})
        assertEquals("1h", state.currentOption().id)
        assertEquals("1 hora", state.currentOption().label)
    }

    @Test fun selectingOptionPersistsNormalizedId() {
        var stored: String? = null
        val state = SettingsMemoryOptimizerState(current = { stored }, persist = { stored = it })
        assertEquals("2h", state.select("2h").id)
        assertEquals("2h", stored)
    }
}

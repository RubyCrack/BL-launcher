package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsMemoryOptimizerStateTest {
    @Test fun invalidStoredValueRendersRecommendedFiveMinutes() {
        val state = SettingsMemoryOptimizerState(current = { "broken" }, persist = {})
        assertEquals("5m", state.currentOption().id)
        assertEquals("5 minutos (recomendado)", state.currentOption().label)
    }

    @Test fun selectingOptionPersistsNormalizedId() {
        var stored: String? = null
        val state = SettingsMemoryOptimizerState(current = { stored }, persist = { stored = it })
        assertEquals("2h", state.select("2h").id)
        assertEquals("2h", stored)
    }
}

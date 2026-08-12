package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsWifiUpdateGateTest {
    @Test
    fun noGenerationIsAcceptedBeforeActivation() {
        val gate = SettingsWifiUpdateGate()

        assertFalse(gate.isActive(0L))
    }

    @Test
    fun clearInvalidatesAnAlreadyQueuedWifiResult() {
        val gate = SettingsWifiUpdateGate()

        val queuedGeneration = gate.activate()
        gate.clear()

        assertFalse(gate.isActive(queuedGeneration))
    }

    @Test
    fun latestWifiBindingAcceptsItsOwnResult() {
        val gate = SettingsWifiUpdateGate()

        val activeGeneration = gate.activate()

        assertTrue(gate.isActive(activeGeneration))
    }

    @Test
    fun freshActivationAfterClearAcceptsOnlyTheNewGeneration() {
        val gate = SettingsWifiUpdateGate()

        val queuedGeneration = gate.activate()
        gate.clear()
        val freshGeneration = gate.activate()

        assertFalse(gate.isActive(queuedGeneration))
        assertTrue(gate.isActive(freshGeneration))
    }
}

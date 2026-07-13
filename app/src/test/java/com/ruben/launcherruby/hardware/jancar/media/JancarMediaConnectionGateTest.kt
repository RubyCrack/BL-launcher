package com.ruben.launcherruby.hardware.jancar.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JancarMediaConnectionGateTest {

    @Test fun acceptedBindingBlocksDuplicateStartUntilBindingIsReleased() {
        val gate = JancarMediaConnectionGate()

        assertTrue(gate.claimBinding())
        gate.onBindResult(true)
        assertFalse(gate.claimBinding())
        gate.onBindingReleased()
        assertTrue(gate.claimBinding())
    }

    @Test fun rejectedBindingAllowsRetry() {
        val gate = JancarMediaConnectionGate()

        assertTrue(gate.claimBinding())
        gate.onBindResult(false)
        assertTrue(gate.claimBinding())
    }

    @Test fun serviceDisconnectStopsPollingWithoutReleasingBinding() {
        val gate = JancarMediaConnectionGate()

        assertTrue(gate.claimBinding())
        gate.onBindResult(true)
        assertTrue(gate.onConnected())
        assertFalse(gate.onConnected())
        assertTrue(gate.onConnectionLost())
        assertFalse(gate.claimBinding())
        assertTrue(gate.onConnected())
    }
}

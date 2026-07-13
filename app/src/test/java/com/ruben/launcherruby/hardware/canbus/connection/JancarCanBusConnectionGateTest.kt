package com.ruben.launcherruby.hardware.canbus.connection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JancarCanBusConnectionGateTest {

    @Test fun receiverRegistrationCanOnlyBeClaimedOnce() {
        val gate = JancarCanBusConnectionGate()
        assertTrue(gate.claimReceiverRegistration())
        assertFalse(gate.claimReceiverRegistration())
    }

    @Test fun rejectedReceiverRegistrationAllowsRetry() {
        val gate = JancarCanBusConnectionGate()
        assertTrue(gate.claimReceiverRegistration())
        gate.onReceiverRegistrationResult(false)
        assertTrue(gate.claimReceiverRegistration())
    }

    @Test fun acceptedBindingBlocksDuplicateStartUntilCleared() {
        val gate = JancarCanBusConnectionGate()
        assertTrue(gate.claimBinding())
        gate.onBindResult(true)
        assertFalse(gate.claimBinding())
        assertTrue(gate.clearBinding())
        assertTrue(gate.claimBinding())
    }

    @Test fun rejectedBindingAllowsRetry() {
        val gate = JancarCanBusConnectionGate()
        assertTrue(gate.claimBinding())
        gate.onBindResult(false)
        assertTrue(gate.claimBinding())
    }
}

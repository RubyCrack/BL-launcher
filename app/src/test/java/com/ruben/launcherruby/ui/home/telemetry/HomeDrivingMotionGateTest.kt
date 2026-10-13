package com.ruben.launcherruby.ui.home.telemetry

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDrivingMotionGateTest {
    @Test fun disallowedSteadyStateCancelsOnceButEachAllowedToDisallowedTransitionCancels() {
        val gate = HomeDrivingMotionGate()
        assertTrue(gate.shouldCancel(false))
        assertFalse(gate.shouldCancel(false))
        assertFalse(gate.shouldCancel(true))
        assertTrue(gate.shouldCancel(false))
    }

    @Test fun explicitPauseOrReverseCancellationLeavesPolicyInDisallowedState() {
        val gate = HomeDrivingMotionGate()
        assertFalse(gate.shouldCancel(true))
        gate.forceCancel()
        assertFalse(gate.shouldCancel(false))
        assertFalse(gate.shouldCancel(false))
    }
}

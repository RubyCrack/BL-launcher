package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionThrottleGateTest {

    @Test fun rejectsRapidSecondActionAndAcceptsAfterInterval() {
        val gate = ActionThrottleGate(minIntervalMs = 600L)

        assertTrue(gate.tryAcquire(1_000L))
        assertFalse(gate.tryAcquire(1_300L))
        assertTrue(gate.tryAcquire(1_600L))
    }
}

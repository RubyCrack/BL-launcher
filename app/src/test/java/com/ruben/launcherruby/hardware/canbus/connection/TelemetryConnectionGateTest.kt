package com.ruben.launcherruby.hardware.canbus.connection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryConnectionGateTest {
    @Test fun startIsIdempotentAndStopInvalidatesCallbacks() {
        val gate = TelemetryConnectionGate()
        val first = requireNotNull(gate.start())
        assertNull(gate.start())
        assertTrue(gate.accepts(first))

        gate.stop()

        assertFalse(gate.accepts(first))
        assertFalse(gate.isStarted)
    }

    @Test fun restartUsesNewGeneration() {
        val gate = TelemetryConnectionGate()
        val first = requireNotNull(gate.start())
        gate.stop()
        val second = requireNotNull(gate.start())

        assertNotEquals(first, second)
        assertTrue(gate.accepts(second))
    }
}

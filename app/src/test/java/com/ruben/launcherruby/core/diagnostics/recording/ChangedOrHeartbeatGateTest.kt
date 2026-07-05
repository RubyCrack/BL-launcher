package com.ruben.launcherruby.core.diagnostics.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangedOrHeartbeatGateTest {

    @Test fun firstSignatureIsLogged() {
        val decision = ChangedOrHeartbeatGate(10_000L).evaluate("same", 1_000L)
        assertTrue(decision.shouldLog)
        assertEquals(0, decision.suppressed)
    }

    @Test fun repeatedSignatureIsSuppressedBeforeHeartbeat() {
        val gate = ChangedOrHeartbeatGate(10_000L)
        gate.evaluate("same", 1_000L)
        val decision = gate.evaluate("same", 5_000L)
        assertFalse(decision.shouldLog)
    }

    @Test fun changedSignatureLogsImmediatelyWithSuppressedCount() {
        val gate = ChangedOrHeartbeatGate(10_000L)
        gate.evaluate("a", 1_000L)
        gate.evaluate("a", 2_000L)
        val decision = gate.evaluate("b", 3_000L)
        assertTrue(decision.shouldLog)
        assertEquals(1, decision.suppressed)
    }

    @Test fun heartbeatLogsUnchangedSignature() {
        val gate = ChangedOrHeartbeatGate(10_000L)
        gate.evaluate("same", 1_000L)
        gate.evaluate("same", 2_000L)
        val decision = gate.evaluate("same", 11_000L)
        assertTrue(decision.shouldLog)
        assertEquals(1, decision.suppressed)
    }

    @Test fun rawModeLogsEveryEvent() {
        val gate = ChangedOrHeartbeatGate(10_000L)
        gate.evaluate("same", 1_000L)
        assertTrue(gate.evaluate("same", 2_000L, verbose = true).shouldLog)
    }
}

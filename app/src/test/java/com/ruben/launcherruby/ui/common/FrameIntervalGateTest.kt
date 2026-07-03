package com.ruben.launcherruby.ui.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameIntervalGateTest {

    @Test fun firstFrameRunsAndEarlyFrameIsRejected() {
        val gate = FrameIntervalGate(minIntervalMs = 33L)

        assertTrue(gate.shouldRun(1_000L))
        assertFalse(gate.shouldRun(1_032L))
    }

    @Test fun frameAtIntervalBoundaryRuns() {
        val gate = FrameIntervalGate(minIntervalMs = 33L)

        assertTrue(gate.shouldRun(1_000L))
        assertTrue(gate.shouldRun(1_033L))
    }

    @Test fun backwardsClockStartsANewInterval() {
        val gate = FrameIntervalGate(minIntervalMs = 33L)

        assertTrue(gate.shouldRun(1_000L))
        assertTrue(gate.shouldRun(900L))
        assertFalse(gate.shouldRun(932L))
        assertTrue(gate.shouldRun(933L))
    }

    @Test fun resetAllowsTheNextFrameImmediately() {
        val gate = FrameIntervalGate(minIntervalMs = 33L)
        assertTrue(gate.shouldRun(1_000L))

        gate.reset()

        assertTrue(gate.shouldRun(1_001L))
    }

    @Test fun changingIntervalResetsTheFrameClock() {
        val gate = FrameIntervalGate(minIntervalMs = 33L)
        assertTrue(gate.shouldRun(1_000L))

        gate.updateInterval(50L)

        assertTrue(gate.shouldRun(1_001L))
        assertFalse(gate.shouldRun(1_050L))
        assertTrue(gate.shouldRun(1_051L))
    }
}

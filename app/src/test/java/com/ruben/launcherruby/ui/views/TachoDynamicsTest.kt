package com.ruben.launcherruby.ui.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TachoDynamicsTest {

    @Test
    fun interpolationAdvancesMonotonicallyAndSnapsWithinThreshold() {
        val dynamics = TachoDynamics(maxRpm = 5_000f)
        assertTrue(dynamics.setTarget(3_500, nowMs = 100L, animate = true, trackPeak = true))
        var prevDisplay = 0f
        var timeMs = 116L
        repeat(20) {
            dynamics.stepFrame(nowMs = timeMs, nowNs = timeMs * 1_000_000L)
            assertTrue(dynamics.displayRpm >= prevDisplay)
            assertTrue(dynamics.displayRpm <= 3_500f)
            prevDisplay = dynamics.displayRpm
            timeMs += 16L
        }
        assertTrue("Expected display to approach 3500, got ${dynamics.displayRpm}", dynamics.displayRpm > 3_450f)

        dynamics.alignDisplay(3_497f)
        dynamics.stepFrame(nowMs = timeMs, nowNs = timeMs * 1_000_000L)
        assertEquals(3_500f, dynamics.displayRpm, 0f)
        assertFalse(dynamics.needsNextFrame)
        assertEquals(0L, dynamics.peakWakeAtMs)
    }

    @Test
    fun peakHoldKeepsItsDeadlineUntilDecayStarts() {
        val dynamics = TachoDynamics(maxRpm = 5_000f)
        assertTrue(dynamics.setTarget(4_200, nowMs = 500L, animate = true, trackPeak = true))
        dynamics.alignDisplay(4_200f)
        dynamics.stepFrame(nowMs = 516L, nowNs = 516_000_000L)

        assertTrue(dynamics.setTarget(1_500, nowMs = 1_000L, animate = true, trackPeak = true))

        dynamics.alignDisplay(1_500f)
        dynamics.stepFrame(nowMs = 1_600L, nowNs = 1_600_000_000L)
        assertEquals(4_200f, dynamics.peakRpm, 0f)
        assertFalse(dynamics.needsNextFrame)
        assertEquals(2_100L, dynamics.peakWakeAtMs)

        dynamics.stepFrame(nowMs = 1_900L, nowNs = 1_900_000_000L)
        assertEquals(4_200f, dynamics.peakRpm, 0f)
        assertFalse(dynamics.needsNextFrame)
        assertEquals(2_100L, dynamics.peakWakeAtMs)

        dynamics.stepFrame(nowMs = 2_100L, nowNs = 2_100_000_000L)
        assertTrue(dynamics.peakRpm < 4_200f)
        assertTrue(dynamics.needsNextFrame)
        assertEquals(0L, dynamics.peakWakeAtMs)
    }

    @Test
    fun renderSweepDoesNotRaisePeakAndSchedulesPeakWakeBelowHeldPeak() {
        val dynamics = TachoDynamics(maxRpm = 5_000f)
        dynamics.setTarget(3_800, nowMs = 100L, animate = true, trackPeak = true)
        dynamics.alignDisplay(3_800f)
        assertEquals(3_800f, dynamics.peakRpm, 0f)

        // Sweep higher does not raise peak
        assertTrue(dynamics.setTarget(5_000, nowMs = 200L, animate = true, trackPeak = false))
        assertEquals(3_800f, dynamics.peakRpm, 0f)

        assertTrue(dynamics.setTarget(900, nowMs = 300L, animate = true, trackPeak = false))
        dynamics.alignDisplay(900f)
        dynamics.stepFrame(nowMs = 316L, nowNs = 316_000_000L)
        assertEquals(1_400L, dynamics.peakWakeAtMs)
        assertEquals(3_800f, dynamics.peakRpm, 0f)
    }

    @Test
    fun snapDisabledSnapsBothDisplayAndPeakAndClearsHold() {
        val dynamics = TachoDynamics(maxRpm = 5_000f)
        dynamics.setTarget(4_400, nowMs = 100L, animate = true, trackPeak = true)
        dynamics.alignDisplay(4_400f)
        dynamics.setTarget(1_200, nowMs = 200L, animate = true, trackPeak = true)
        dynamics.alignDisplay(1_200f)
        dynamics.stepFrame(nowMs = 500L, nowNs = 500_000_000L)
        assertTrue(dynamics.peakWakeAtMs > 0L)

        assertTrue(dynamics.snapDisabled())
        assertEquals(1_200f, dynamics.displayRpm, 0f)
        assertEquals(1_200f, dynamics.peakRpm, 0f)
        assertFalse(dynamics.needsNextFrame)
        assertEquals(0L, dynamics.peakWakeAtMs)
        assertFalse(dynamics.snapDisabled())
    }

    @Test
    fun resetRestoresRealRpmAndClearsSyntheticSweepAndHold() {
        val dynamics = TachoDynamics(maxRpm = 5_000f)
        dynamics.setTarget(1_600, nowMs = 100L, animate = true, trackPeak = true)
        dynamics.setTarget(4_900, nowMs = 200L, animate = true, trackPeak = false)
        dynamics.stepFrame(nowMs = 250L, nowNs = 250_000_000L)

        dynamics.reset()
        assertEquals(1_600f, dynamics.targetRpm, 0f)
        assertEquals(1_600f, dynamics.displayRpm, 0f)
        assertEquals(1_600f, dynamics.peakRpm, 0f)
        assertFalse(dynamics.needsNextFrame)
        assertEquals(0L, dynamics.peakWakeAtMs)
    }
}

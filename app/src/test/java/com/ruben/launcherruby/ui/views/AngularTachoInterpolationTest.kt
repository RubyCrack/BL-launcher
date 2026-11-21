package com.ruben.launcherruby.ui.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AngularTachoInterpolationTest {

    @Test
    fun rpmLerpFollowsEngineAccelerationSmoothly() {
        var currentRpm = 800f // ralentí
        val targetRpm = 3500f // acelerón
        val dtNs = 16_666_667L // 60 fps

        // 12 frames a 60 fps (~200ms) usando la función real de TachoDynamics
        for (i in 0 until 12) {
            currentRpm = TachoDynamics.stepDisplayRpm(currentRpm, targetRpm, dtNs)
        }

        // Debe haber alcanzado > 96% de las RPM objetivo rápidamente sin sobrepasar
        assertTrue("RPM reached was $currentRpm", currentRpm > 3400f)
        assertTrue(currentRpm <= targetRpm)
    }

    @Test
    fun rpmInterpolationBridgesSlowObdIntervalsWithoutOvershoot() {
        var currentRpm = 1000f
        val targetRpm = 3200f
        // 30fps budget (~33ms frames) bridging a ~165ms OBD gap
        val frameDtNs = 33_000_000L
        var previous = currentRpm
        repeat(5) {
            currentRpm = TachoDynamics.stepDisplayRpm(currentRpm, targetRpm, frameDtNs)
            assertTrue(currentRpm >= previous)
            assertTrue(currentRpm <= targetRpm)
            previous = currentRpm
        }
        assertTrue("Expected smooth advance over 165ms OBD window, got $currentRpm", currentRpm > 2900f)
    }

    @Test
    fun rpmSnapStopsAnimationCleanlyAtSteadyState() {
        val currentRpm = 2997f
        val targetRpm = 3000f

        assertEquals(targetRpm, TachoDynamics.stepDisplayRpm(currentRpm, targetRpm, 16_000_000L), 0f)
    }

    @Test
    fun peakHoldWaitsDuringHoldWindowThenDecaysSmoothlyToDisplayRpm() {
        val held = TachoDynamics.stepPeakRpm(
            currentPeak = 4200f,
            displayRpm = 1800f,
            holdElapsedMs = 800L,
            dtNs = 33_000_000L
        )
        assertEquals(4200f, held, 0f)

        var peak = 4200f
        repeat(80) {
            peak = TachoDynamics.stepPeakRpm(
                currentPeak = peak,
                displayRpm = 1800f,
                holdElapsedMs = 1_500L,
                dtNs = 33_000_000L
            )
        }
        assertEquals(1800f, peak, 0.01f)
    }

    @Test
    fun frameStepCoordinatesDisplayConvergenceAndDelayedPeakDecay() {
        val dynamics = TachoDynamics(maxRpm = 5_000f)
        assertTrue(dynamics.setTarget(4_200, nowMs = 500L, animate = true, trackPeak = true))
        dynamics.stepFrame(nowMs = 516L, nowNs = 16_000_000L)
        assertTrue(dynamics.setTarget(1_800, nowMs = 1_000L, animate = true, trackPeak = true))

        // Snap display close enough so it converges immediately on next frame
        dynamics.alignDisplay(1_800f)
        dynamics.stepFrame(nowMs = 1_600L, nowNs = 1_600_000_000L)
        assertEquals(2_100L, dynamics.peakWakeAtMs)
        assertEquals(4_200f, dynamics.peakRpm, 0f)
        assertFalse(dynamics.needsNextFrame)

        dynamics.stepFrame(nowMs = 2_200L, nowNs = 2_200_000_000L)
        assertTrue(dynamics.peakRpm < 4_200f)
        assertTrue(dynamics.needsNextFrame)
    }

    @Test
    fun sweepDoesNotRecordPeakHoldEvenAtMaxRpm() {
        val dynamics = TachoDynamics(maxRpm = 5_000f)
        dynamics.setTarget(800, nowMs = 100L, animate = true, trackPeak = true)
        dynamics.alignDisplay(800f)

        dynamics.setTarget(5_000, nowMs = 200L, animate = true, trackPeak = false)
        repeat(10) { i ->
            dynamics.stepFrame(nowMs = 216L + i * 16L, nowNs = (216L + i * 16L) * 1_000_000L)
        }
        assertTrue(dynamics.displayRpm > 800f)
        assertEquals(800f, dynamics.peakRpm, 0f)

        dynamics.setTarget(800, nowMs = 600L, animate = true, trackPeak = false)
        assertEquals(800f, dynamics.peakRpm, 0f)
    }

    @Test
    fun telemetryRestoresPeakAfterSweepAndResetDiscardsSyntheticTarget() {
        val dynamics = TachoDynamics(maxRpm = 5_000f)
        dynamics.setTarget(800, nowMs = 100L, animate = true, trackPeak = false)
        dynamics.setTarget(800, nowMs = 200L, animate = true, trackPeak = true)
        assertEquals(800f, dynamics.peakRpm, 0f)

        dynamics.setTarget(4_800, nowMs = 300L, animate = true, trackPeak = false)
        dynamics.reset()
        assertEquals(800f, dynamics.targetRpm, 0f)
        assertEquals(800f, dynamics.peakRpm, 0f)
    }

    @Test
    fun disablingAnimationClearsFrozenPeakTogetherWithDisplayEvenWhenTargetRepeats() {
        val dynamics = TachoDynamics(maxRpm = 5_000f)
        dynamics.setTarget(4_200, nowMs = 100L, animate = true, trackPeak = true)
        dynamics.alignDisplay(4_200f)
        dynamics.setTarget(800, nowMs = 200L, animate = true, trackPeak = true)
        dynamics.alignDisplay(800f)
        assertEquals(4_200f, dynamics.peakRpm, 0f)

        // Repeated identical RPM when animations are disabled must clear the frozen peak
        assertTrue(dynamics.setTarget(800, nowMs = 300L, animate = false, trackPeak = true))
        assertEquals(800f, dynamics.displayRpm, 0f)
        assertEquals(800f, dynamics.peakRpm, 0f)

        // Also test direct snapDisabled transition when onDraw notices animations turned off
        dynamics.setTarget(4_500, nowMs = 400L, animate = true, trackPeak = true)
        dynamics.setTarget(900, nowMs = 500L, animate = true, trackPeak = true)
        assertTrue(dynamics.snapDisabled())
        assertEquals(900f, dynamics.displayRpm, 0f)
        assertEquals(900f, dynamics.peakRpm, 0f)
    }
}

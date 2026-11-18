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
        val duringHold = TachoDynamics.stepFrame(
            currentDisplay = 1800f,
            targetRpm = 1800f,
            currentPeak = 4200f,
            holdStartMs = 1_000L,
            nowMs = 1_600L,
            dtNs = 33_000_000L
        )
        assertEquals(4200f, duringHold.peakRpm, 0f)
        assertFalse(duringHold.needsNextFrame)

        val afterHold = TachoDynamics.stepFrame(
            currentDisplay = 1800f,
            targetRpm = 1800f,
            currentPeak = 4200f,
            holdStartMs = 1_000L,
            nowMs = 2_200L,
            dtNs = 33_000_000L
        )
        assertTrue(afterHold.peakRpm < 4200f)
        assertTrue(afterHold.needsNextFrame)
    }
}

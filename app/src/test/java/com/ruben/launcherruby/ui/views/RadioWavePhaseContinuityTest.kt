package com.ruben.launcherruby.ui.views

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioWavePhaseContinuityTest {
    @Test
    fun crossingFirstBaseTurnKeepsAllThreeOscillatorsContinuous() {
        assertContinuousAcross((2.0 * PI).toFloat())
    }

    @Test
    fun crossingCommonPeriodWrapsAndKeepsAllThreeOscillatorsContinuous() {
        val boundary = (20.0 * PI).toFloat()
        val before = boundary - 0.001f
        val after = RadioWaveView.advanceSimulatedPhase(before, 1L)
        assertTrue("phase should wrap at the common period", after < before)
        assertContinuousAcross(boundary)
    }

    private fun assertContinuousAcross(boundary: Float) {
        val before = boundary - 0.001f
        val after = RadioWaveView.advanceSimulatedPhase(before, 1L)
        for ((frequency, offset) in listOf(1.0 to 0.0, 1.7 to 1.0, 0.8 to 2.0)) {
            for (bar in 0 until 24) {
                val barPhase = bar * 0.45 * frequency + offset
                val change = abs(sin(after * frequency + barPhase) - sin(before * frequency + barPhase))
                assertTrue("oscillator $frequency, bar $bar jumped $change", change < 0.01)
            }
        }
    }
}

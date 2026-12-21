package com.ruben.launcherruby.hardware.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ObdGearEstimatorTest {

    @Test
    fun detectsAllFiveC4HdiGearsAfterTwoAgreeingSamples() {
        val estimator = ObdGearEstimator()
        val cases = listOf(
            Triple(1_120, 10, "1"),
            Triple(1_800, 30, "2"),
            Triple(1_850, 50, "3"),
            Triple(2_080, 80, "4"),
            Triple(2_520, 120, "5")
        )
        for ((rpm, speed, expected) in cases) {
            estimator.estimate(rpm, speed)
            assertEquals("Expected gear $expected for $rpm rpm / $speed km/h", expected, estimator.estimate(rpm, speed))
        }
    }

    @Test
    fun cannotInferGearAtLowSpeedOrWhenEngineIsOff() {
        val estimator = ObdGearEstimator()
        estimator.estimate(1_120, 10)
        assertEquals("1", estimator.estimate(1_120, 10))
        assertNull(estimator.estimate(750, 0))
        assertNull(estimator.estimate(800, 2))
        assertNull(estimator.estimate(800, 3))
        assertNull(estimator.estimate(0, 0))
        assertNull(estimator.estimate(350, 10))
        assertNull(estimator.estimate(null, 50))
        assertNull(estimator.estimate(1_800, null))
    }

    @Test
    fun debouncesSingleSampleGlitchAndClearsAfterTwoClutchInSamples() {
        val estimator = ObdGearEstimator()
        estimator.estimate(1_850, 50)
        assertEquals("3", estimator.estimate(1_850, 50))

        // Single out-of-band sample keeps confirmed gear 3.
        assertEquals("3", estimator.estimate(900, 50))
        // Second consecutive out-of-band sample clears gear (clutch in / shift).
        assertNull(estimator.estimate(900, 50))

        // Single sample in 4th does not confirm yet; second confirms.
        assertNull(estimator.estimate(2_080, 80))
        assertEquals("4", estimator.estimate(2_080, 80))
    }

    @Test
    fun resetClearsConfirmedGear() {
        val estimator = ObdGearEstimator()
        estimator.estimate(2_520, 120)
        assertEquals("5", estimator.estimate(2_520, 120))
        estimator.reset()
        assertNull(estimator.estimate(1_000, 50))
    }

    @Test
    fun negativeOrNullSpeedResetsConfirmedGear() {
        val estimator = ObdGearEstimator()
        estimator.estimate(1_850, 50)
        assertEquals("3", estimator.estimate(1_850, 50))

        assertNull(estimator.estimate(1_850, -5))
        assertNull(estimator.estimate(1_850, 50)) // must re-confirm from scratch

        estimator.estimate(1_850, 50)
        assertEquals("3", estimator.estimate(1_850, 50))
        assertNull(estimator.estimate(1_850, null))
        assertNull(estimator.estimate(1_850, 50)) // must re-confirm after null speed
    }
}

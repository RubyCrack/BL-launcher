package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapHeadingReliabilityLatchTest {

    @Test
    fun slowHeadingUsesEnterAndExitHysteresis() {
        val latch = MapHeadingReliabilityLatch()

        assertHeading(latch.update(2.49f, 10f), expectedBearing = 0f, expectedReliable = false)
        assertHeading(latch.update(2.5f, 20f), expectedBearing = 20f, expectedReliable = true)
        assertHeading(latch.update(2f, 30f), expectedBearing = 30f, expectedReliable = true)
        assertHeading(latch.update(1.5f, 40f), expectedBearing = 40f, expectedReliable = true)
        assertHeading(latch.update(1.49f, 90f), expectedBearing = 40f, expectedReliable = false)
        assertHeading(latch.update(2f, 100f), expectedBearing = 40f, expectedReliable = false)
        assertHeading(latch.update(2.5f, 120f), expectedBearing = 120f, expectedReliable = true)
    }

    @Test
    fun missingBearingCannotEnterButDoesNotDropReliableHeading() {
        val latch = MapHeadingReliabilityLatch()

        assertHeading(latch.update(3f, null), expectedBearing = 0f, expectedReliable = false)
        assertHeading(latch.update(3f, 45f), expectedBearing = 45f, expectedReliable = true)
        assertHeading(latch.update(3f, null), expectedBearing = 45f, expectedReliable = true)
    }

    @Test
    fun resetClearsReliabilityAndFrozenHeading() {
        val latch = MapHeadingReliabilityLatch()
        latch.update(3f, 70f)

        latch.reset()

        assertHeading(latch.update(2f, 110f), expectedBearing = 0f, expectedReliable = false)
    }

    private fun assertHeading(
        actual: MapHeadingUpdate,
        expectedBearing: Float,
        expectedReliable: Boolean
    ) {
        assertEquals(expectedBearing, actual.bearing, 0f)
        if (expectedReliable) assertTrue(actual.isReliable) else assertFalse(actual.isReliable)
    }
}

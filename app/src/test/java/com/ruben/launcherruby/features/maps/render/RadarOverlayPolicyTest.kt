package com.ruben.launcherruby.features.maps.render

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarOverlayPolicyTest {

    @Test
    fun `candidate must be inside threshold and closer than current selection`() {
        assertTrue(isCloserRadar(distance = 0.004, currentMinimum = 0.006, threshold = 0.009))
        assertFalse(isCloserRadar(distance = 0.010, currentMinimum = 0.020, threshold = 0.009))
        assertFalse(isCloserRadar(distance = 0.007, currentMinimum = 0.006, threshold = 0.009))
    }
}

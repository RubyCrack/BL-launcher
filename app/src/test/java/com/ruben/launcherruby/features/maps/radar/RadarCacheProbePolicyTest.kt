package com.ruben.launcherruby.features.maps.radar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarCacheProbePolicyTest {

    @Test
    fun deliveredCacheZoneIsLoadedOnlyOnceWhileLocationRemainsEligible() {
        val policy = RadarCacheProbePolicy()
        assertTrue(policy.shouldProbe(latitude = 40.0, longitude = -3.0))

        policy.recordHit(anchorLatitude = 40.0, anchorLongitude = -3.0)

        assertFalse(policy.shouldProbe(latitude = 40.0, longitude = -3.0))
        assertFalse(policy.shouldProbe(latitude = 40.10, longitude = -3.0))
        assertTrue(policy.shouldProbe(latitude = 40.12, longitude = -3.0))
    }

    @Test
    fun cacheMissIsNotRetriedUntilLocationMovesOneKilometre() {
        val policy = RadarCacheProbePolicy()
        policy.recordMiss(latitude = 40.0, longitude = -3.0)

        assertFalse(policy.shouldProbe(latitude = 40.005, longitude = -3.0))
        assertTrue(policy.shouldProbe(latitude = 40.01, longitude = -3.0))
    }

    @Test
    fun resetAllowsTheSameCacheZoneToBeProbedAgain() {
        val policy = RadarCacheProbePolicy()
        policy.recordHit(anchorLatitude = 40.0, anchorLongitude = -3.0)
        assertFalse(policy.shouldProbe(latitude = 40.0, longitude = -3.0))

        policy.reset()

        assertTrue(policy.shouldProbe(latitude = 40.0, longitude = -3.0))
    }
}

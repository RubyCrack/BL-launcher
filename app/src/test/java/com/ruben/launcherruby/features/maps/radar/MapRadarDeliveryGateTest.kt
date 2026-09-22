package com.ruben.launcherruby.features.maps.radar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapRadarDeliveryGateTest {
    @Test
    fun disablingRejectsPendingCacheAndNetworkDeliveries() {
        val gate = MapRadarDeliveryGate()
        gate.enable()
        val cache = requireNotNull(gate.newCacheRequest())
        val network = requireNotNull(gate.newNetworkRequest())

        gate.disable()

        assertFalse(gate.acceptCache(cache))
        assertFalse(gate.acceptNetworkSuccess(network))
    }

    @Test
    fun networkSuccessSupersedesPendingCacheDelivery() {
        val gate = MapRadarDeliveryGate()
        gate.enable()
        val cache = requireNotNull(gate.newCacheRequest())
        val network = requireNotNull(gate.newNetworkRequest())

        assertTrue(gate.acceptNetworkSuccess(network))
        assertFalse(gate.acceptCache(cache))
    }

    @Test
    fun networkFailureKeepsPendingCacheDeliveryValid() {
        val gate = MapRadarDeliveryGate()
        gate.enable()
        val cache = requireNotNull(gate.newCacheRequest())
        val network = requireNotNull(gate.newNetworkRequest())

        assertTrue(gate.acceptNetworkFailure(network))

        assertTrue(gate.acceptCache(cache))
    }

    @Test
    fun mapReplacementRejectsDeliveriesFromPreviousMap() {
        val gate = MapRadarDeliveryGate()
        gate.enable()
        val cache = requireNotNull(gate.newCacheRequest())
        val network = requireNotNull(gate.newNetworkRequest())

        gate.replaceMap()

        assertFalse(gate.acceptCache(cache))
        assertFalse(gate.acceptNetworkSuccess(network))
    }

    @Test
    fun releaseCannotBeReenabled() {
        val gate = MapRadarDeliveryGate()

        gate.release()
        gate.enable()

        assertNull(gate.newCacheRequest())
        assertNull(gate.newNetworkRequest())
    }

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

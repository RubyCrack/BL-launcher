package com.ruben.launcherruby.features.maps.radar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapRadarDeliveryGateTest {
    @Test
    fun disablingRejectsPendingRequest() {
        val gate = MapRadarDeliveryGate()
        gate.enable()
        val request = requireNotNull(gate.newRequest())

        gate.disable()

        assertFalse(gate.accepts(request))
    }

    @Test
    fun requestsInSameLifecycleRemainValid() {
        val gate = MapRadarDeliveryGate()
        gate.enable()
        val old = requireNotNull(gate.newRequest())
        val current = requireNotNull(gate.newRequest())

        assertTrue(gate.accepts(old))
        assertTrue(gate.accepts(current))
    }

    @Test
    fun releaseCannotBeReenabled() {
        val gate = MapRadarDeliveryGate()

        gate.release()
        gate.enable()

        assertNull(gate.newRequest())
    }
}

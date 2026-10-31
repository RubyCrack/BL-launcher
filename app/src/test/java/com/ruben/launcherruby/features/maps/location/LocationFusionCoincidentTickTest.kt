package com.ruben.launcherruby.features.maps.location

import org.junit.Assert.*
import org.junit.Test

class LocationFusionCoincidentTickTest {
    @Test fun aTickInTheSameMillisecondCannotDisableGpsJumpAttenuation() {
        val adjacent = correctionAfterTick(1999L)
        val coincident = correctionAfterTick(2000L)
        assertTrue("Coincident tick allowed a $coincident m correction", coincident < 100.0)
        assertEquals("Veto must depend on GPS samples rather than ticker timing", adjacent, coincident, 0.1)
    }

    @Test fun predictionAfterTheFixDoesNotIntegrateTheSameIntervalTwice() {
        val engine = anchored()
        val corrected = requireNotNull(engine.onGpsFix(40.0 + 10.0 / 111320.0, -3.0,
            5f, 0f, true, 2000L))
        val held = requireNotNull(engine.predict(SpeedSample(10f, SpeedSource.CAN, 2000L),
            null, 0L, false, 2000L))
        assertEquals(LocationFusionEngine.Source.HOLD, held.source)
        assertEquals(corrected.lat, held.lat, 0.0)
        val next = requireNotNull(engine.predict(SpeedSample(10f, SpeedSource.CAN, 2001L),
            null, 0L, false, 2001L))
        assertEquals(0.01, LocationFusionEngine.distanceM(held.lat, held.lng, next.lat, next.lng), 0.001)
    }

    private fun anchored() = LocationFusionEngine().apply {
        onVehicleSpeed(10f, true)
        onGpsFix(40.0, -3.0, 5f, 0f, true, 1000L)
    }

    private fun correctionAfterTick(tickAt: Long): Double {
        val engine = anchored()
        val predicted = requireNotNull(engine.predict(SpeedSample(10f, SpeedSource.CAN, tickAt),
            null, 0L, false, tickAt))
        val corrected = requireNotNull(engine.onGpsFix(40.0 + 300.0 / 111320.0, -3.0,
            5f, 0f, true, 2000L))
        return LocationFusionEngine.distanceM(predicted.lat, predicted.lng, corrected.lat, corrected.lng)
    }
}

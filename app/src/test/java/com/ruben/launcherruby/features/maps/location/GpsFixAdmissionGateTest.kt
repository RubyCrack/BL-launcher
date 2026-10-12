package com.ruben.launcherruby.features.maps.location

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsFixAdmissionGateTest {
    @Test fun admitsOnlyFreshOrderedMeasurementsAndDoesNotConsumeInvalidTimestamps() {
        val gate = GpsFixAdmissionGate()
        assertFalse(gate.accepts(0, 20_000))
        assertFalse(gate.accepts(1_000, 20_000))
        assertFalse(gate.accepts(30_000, 20_000))
        assertTrue(gate.accepts(5_000, 20_000))
        assertFalse(gate.accepts(5_000, 20_001))
        assertFalse(gate.accepts(4_999, 20_001))
        assertTrue(gate.accepts(20_000, 20_001))
    }
}

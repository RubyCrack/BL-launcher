package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapAssetLoadGateTest {
    @Test
    fun cachedStyle_skipsReloadUntilResourceChanges() {
        val gate = MapAssetLoadGate()
        assertTrue(gate.shouldLoadStyle(10))
        gate.markStyleLoaded(10)
        assertFalse(gate.shouldLoadStyle(10))
        assertTrue(gate.shouldLoadStyle(11))
    }

    @Test
    fun newRequest_invalidatesPreviousGeneration() {
        val gate = MapAssetLoadGate()
        val firstRequest = gate.beginStyleRequest()
        val secondRequest = gate.beginStyleRequest()

        assertFalse(gate.acceptsStyle(firstRequest))
        assertTrue(gate.acceptsStyle(secondRequest))
    }

    @Test
    fun closedGate_rejectsLateResults() {
        val gate = MapAssetLoadGate()
        val generation = gate.generation
        gate.close()
        assertFalse(gate.accepts(generation))
        assertFalse(gate.shouldLoadStyle(10))
    }
}

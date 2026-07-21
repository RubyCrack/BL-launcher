package com.ruben.launcherruby.ui.home.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMapSurfacePolicyTest {

    @Test
    fun performanceDoesNotRequireMap() {
        assertFalse(HomeMapSurfacePolicy.requiresMap("performance"))
    }

    @Test
    fun classicCardAndUnknownRequireMap() {
        assertTrue(HomeMapSurfacePolicy.requiresMap("classic"))
        assertTrue(HomeMapSurfacePolicy.requiresMap("card"))
        assertTrue(HomeMapSurfacePolicy.requiresMap("unknown"))
        assertTrue(HomeMapSurfacePolicy.requiresMap(null))
    }
}

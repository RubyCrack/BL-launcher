package com.ruben.launcherruby.ui.home.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMapSurfacePolicyTest {

    @Test
    fun onlyCardRequiresMap() {
        assertFalse(HomeMapSurfacePolicy.requiresMap("classic"))
        assertTrue(HomeMapSurfacePolicy.requiresMap("card"))
        assertFalse(HomeMapSurfacePolicy.requiresMap("performance"))
        assertFalse(HomeMapSurfacePolicy.requiresMap("unknown"))
        assertFalse(HomeMapSurfacePolicy.requiresMap(null))
    }
}

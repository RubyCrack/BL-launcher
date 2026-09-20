package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MapReleaseCleanupTest {
    @Test
    fun `map consumer detachment reaches overlay after camera failure`() {
        val attempted = mutableListOf<String>()
        val first = IllegalStateException("camera")

        val failure = MapConsumerDetachCleanup.run(
            detachCamera = { attempted += "camera"; throw first },
            detachOverlay = { attempted += "overlay" }
        )

        assertEquals(listOf("camera", "overlay"), attempted)
        assertSame(first, failure)
    }

    @Test
    fun `manager release reaches surface release after an earlier failure`() {
        val attempted = mutableListOf<String>()
        val first = IllegalStateException("detach")

        val failure = MapReleaseCleanup.run(
            detachSurface = { attempted += "detach"; throw first },
            releaseCamera = { attempted += "camera" },
            releaseOverlay = { attempted += "overlay" },
            releaseSurface = { attempted += "surface" }
        )

        assertEquals(listOf("detach", "camera", "overlay", "surface"), attempted)
        assertSame(first, failure)
    }

    @Test
    fun `surface release destroys and clears MapView after an earlier failure`() {
        val attempted = mutableListOf<String>()
        val first = IllegalStateException("detach")

        val failure = MapSurfaceReleaseCleanup.run(
            detachMap = { attempted += "detach"; throw first },
            releaseStartup = { attempted += "startup" },
            releaseAssets = { attempted += "assets" },
            destroyMapView = { attempted += "destroy" },
            clearMapView = { attempted += "clear" }
        )

        assertEquals(listOf("detach", "startup", "assets", "destroy", "clear"), attempted)
        assertSame(first, failure)
    }
}

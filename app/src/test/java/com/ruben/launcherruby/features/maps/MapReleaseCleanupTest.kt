package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MapReleaseCleanupTest {
    @Test
    fun `map consumer detachment reaches radar after camera failure`() {
        val attempted = mutableListOf<String>()
        val first = IllegalStateException("camera")

        val failure = MapConsumerDetachCleanup.run(
            detachCamera = { attempted += "camera"; throw first },
            detachRadar = { attempted += "radar" }
        )

        assertEquals(listOf("camera", "radar"), attempted)
        assertSame(first, failure)
    }

    @Test
    fun `manager release reaches surface release after an earlier failure`() {
        val attempted = mutableListOf<String>()
        val first = IllegalStateException("detach")

        val failure = MapReleaseCleanup.run(
            detachSurface = { attempted += "detach"; throw first },
            releaseCamera = { attempted += "camera" },
            releaseRadar = { attempted += "radar" },
            releaseSurface = { attempted += "surface" }
        )

        assertEquals(listOf("detach", "camera", "radar", "surface"), attempted)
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

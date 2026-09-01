package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapCameraControllerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/maps/MapCameraController.kt"
    )

    @Test
    fun ownsCameraRuntimeBehindExplicitOperations() {
        assertTrue(source.exists())
        val text = source.readText()

        assertTrue(text.contains("internal class MapCameraController"))
        assertTrue(text.contains("fun attachMap(map: GoogleMap, fallbackPosition: LatLng)"))
        assertTrue(text.contains("fun detachMap(map: GoogleMap)"))
        assertTrue(text.contains("fun updateLocation(location: Location)"))
        assertTrue(text.contains("fun centerOnCurrentLocation()"))
        assertTrue(text.contains("fun release()"))
        assertFalse(text.contains("ProfilePrefsManager"))
        assertFalse(text.contains("MapRadarCoordinator"))
    }
}

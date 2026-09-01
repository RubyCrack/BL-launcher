package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapManagerSurfaceIntegrationContractTest {

    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt"
    ).readText()

    @Test
    fun facadeOwnsNoMapViewOrGoogleMapState() {
        assertTrue(source.contains("private val surfaceController = MapSurfaceController("))
        assertTrue(source.contains("private val cameraController = MapCameraController("))
        assertFalse(source.contains("private var mapView:"))
        assertFalse(source.contains("var googleMap:"))
        assertFalse(source.contains(": OnMapReadyCallback"))
    }

    @Test
    fun attachFailureRollsBackBothMapConsumers() {
        val attach = source.substringAfter("private fun attachMap(map: GoogleMap)")
            .substringBefore("private fun detachMap(map: GoogleMap)")
        val cameraAttach = attach.indexOf("cameraController.attachMap(map")
        val radarAttach = attach.indexOf("radarCoordinator.attachMap(map)")
        val rollback = attach.substringAfter("catch (error: Exception)")

        assertTrue(cameraAttach >= 0)
        assertTrue(radarAttach > cameraAttach)
        assertTrue(rollback.contains("radarCoordinator.detachMap(map)"))
        assertTrue(rollback.contains("cameraController.detachMap(map)"))
        assertTrue(rollback.contains("throw error"))
    }

    @Test
    fun attachAndDetachAreSymmetric() {
        assertTrue(source.contains("cameraController.attachMap(map"))
        assertTrue(source.contains("radarCoordinator.attachMap(map)"))
        assertTrue(source.contains("cameraController.detachMap(map)"))
        assertTrue(source.contains("radarCoordinator.detachMap(map)"))
    }
}

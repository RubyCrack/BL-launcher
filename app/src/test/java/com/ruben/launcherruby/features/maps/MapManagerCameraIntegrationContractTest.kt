package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapManagerCameraIntegrationContractTest {

    private val source = File("src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt").readText()

    @Test
    fun delegatesCameraOperationsWithoutOwningCameraRuntime() {
        assertTrue(source.contains("private val cameraController = MapCameraController("))
        assertTrue(source.contains("cameraController.updateLocation(location)"))
        assertTrue(source.contains("cameraController.centerOnCurrentLocation()"))
        assertTrue(source.contains("cameraController.release()"))
        assertFalse(source.contains("private val headingReliabilityLatch"))
        assertFalse(source.contains("private val markerMotionController"))
    }
}

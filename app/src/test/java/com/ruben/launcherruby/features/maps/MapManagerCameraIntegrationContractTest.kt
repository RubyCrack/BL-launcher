package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapManagerCameraIntegrationContractTest {

    private val source = File("src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt").readText()
    private val cameraSource =
        File("src/main/java/com/ruben/launcherruby/features/maps/MapCameraController.kt").readText()

    @Test
    fun delegatesCameraOperationsWithoutOwningCameraRuntime() {
        assertTrue(source.contains("private val cameraController = MapCameraController("))
        assertTrue(source.contains("cameraController.updateLocation(location)"))
        assertTrue(source.contains("cameraController.centerOnCurrentLocation()"))
        assertTrue(source.contains("cameraController.release()"))
        assertFalse(source.contains("private val headingReliabilityLatch"))
        assertFalse(source.contains("private val markerMotionController"))
    }

    @Test
    fun searchMarkerBlocksBothCameraFollowPathsThroughNarrowCallback() {
        assertTrue(
            Regex("canFollowCamera\\s*=\\s*\\{\\s*marcadorDestino\\s*==\\s*null\\s*}")
                .containsMatchIn(source)
        )
        assertTrue(cameraSource.contains("private val canFollowCamera: () -> Boolean"))
        assertEquals(2, Regex("canFollowCamera\\(\\)").findAll(cameraSource).count())

        val forcedUpdate = cameraSource.substringAfter(
            "profileUpdate == MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE"
        ).substringBefore("onProcessedFix(")
        assertTrue(forcedUpdate.contains("canFollowCamera()"))
    }

    @Test
    fun releaseClearsMapOwnedObjectsAndListenersBeforeDestroyingMapView() {
        val release = source.substringAfter("fun liberar()")
            .substringBefore("override fun onMapReady")
        val destroyIndex = release.indexOf("mapView?.onDestroy()")

        assertTrue(destroyIndex >= 0)
        assertTrue(release.contains("marcadorDestino?.remove()"))
        assertTrue(release.contains("marcadorDestino = null"))
        assertTrue(release.contains("setOnCameraMoveStartedListener(null)"))
        assertTrue(release.contains("setOnMapLoadedCallback(null)"))
        assertTrue(release.contains("cameraController.detachMap(map)"))
        assertTrue(release.contains("radarCoordinator.detachMap(map)"))

        listOf(
            "marcadorDestino?.remove()",
            "setOnCameraMoveStartedListener(null)",
            "setOnMapLoadedCallback(null)",
            "cameraController.detachMap(map)",
            "radarCoordinator.detachMap(map)"
        ).forEach { operation ->
            assertTrue("$operation must precede MapView.onDestroy()", release.indexOf(operation) < destroyIndex)
        }
    }
}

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
    fun releaseDetachesSurfaceBeforeReleasingMapConsumers() {
        val release = source.substringAfter("fun liberar()")
            .substringBefore("fun actualizarPosicion")
        val detachIndex = release.indexOf("surfaceController.detachCurrentMap()")
        val surfaceReleaseIndex = release.indexOf("surfaceController.release()")

        assertTrue(detachIndex >= 0)
        assertTrue(surfaceReleaseIndex >= 0)
        assertTrue(release.contains("liberado.compareAndSet(false, true)"))
        assertTrue(release.contains("instanciaActiva.compareAndSet("))
        assertTrue(release.contains("marcadorDestino?.remove()"))
        assertTrue(release.contains("marcadorDestino = null"))
        assertTrue(release.contains("MapReleaseCleanup.run("))
        assertTrue(detachIndex < release.indexOf("cameraController.release()"))
        assertTrue(detachIndex < release.indexOf("radarCoordinator.release()"))
        assertTrue(release.indexOf("cameraController.release()") < surfaceReleaseIndex)
        assertTrue(release.indexOf("radarCoordinator.release()") < surfaceReleaseIndex)
        assertFalse(source.contains("private var mapView"))
        assertFalse(source.contains("override fun onMapReady"))
    }
}

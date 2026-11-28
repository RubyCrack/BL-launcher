package com.ruben.launcherruby.features.maps

import java.io.File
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
        assertTrue(source.contains("cameraController.updateLocation(location, isReal)"))
        assertTrue(source.contains("cameraController.centerOnCurrentLocation()"))
        assertTrue(source.contains("cameraController.release()"))
        assertFalse(source.contains("private val headingReliabilityLatch"))
        assertFalse(source.contains("private val markerMotionController"))
    }

    @Test
    fun autoCenterPauseGatesLocationAndForcedCameraFollowing() {
        assertTrue(
            source.contains("onGesture = { cameraController.pauseAutoCenter(SystemClock.elapsedRealtime()) }")
        )
        assertTrue(cameraSource.contains("shouldFollowCamera = { !paused && !isAutoCenterPaused() }"))
        assertTrue(cameraSource.contains("moverCamaraSiNecesario(position, bearing, settled)"))
        val locationFollow = cameraSource.substringAfter("private fun moverCamaraSiNecesario(")
            .substringBefore("val now =")
        assertTrue(locationFollow.contains("if (released.get() || paused || isAutoCenterPaused()) return"))
        assertFalse(source.contains("marcadorDestino"))
        assertFalse(cameraSource.contains("canFollowCamera"))

        val forcedUpdate = cameraSource.substringAfter(
            "profileUpdate == MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE"
        ).substringBefore("private fun calcularDistanciaDesdeUltimaPosicion")
        assertTrue(forcedUpdate.contains("nuevaPosicion,"))
        assertTrue(forcedUpdate.contains("ultimoBearing,"))
        assertTrue(forcedUpdate.contains("profile,"))
        assertTrue(forcedUpdate.contains("animateDurationMs = cameraAnimateDurationMs()"))

        val liveCameraUpdate = cameraSource.substringAfter("private fun actualizarCamaraEnVivo(\n        posicion: LatLng,")
        assertTrue(liveCameraUpdate.substringBefore("val target =").contains("if (isAutoCenterPaused()) return false"))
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
        assertTrue(release.contains("MapReleaseCleanup.run("))
        assertTrue(detachIndex < release.indexOf("cameraController.release()"))
        assertTrue(detachIndex < release.indexOf("radarCoordinator.release()"))
        assertTrue(release.indexOf("cameraController.release()") < surfaceReleaseIndex)
        assertTrue(release.indexOf("radarCoordinator.release()") < surfaceReleaseIndex)
        assertFalse(source.contains("private var mapView"))
        assertFalse(source.contains("override fun onMapReady"))
    }
}

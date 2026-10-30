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
    fun cameraCadenceIsIndependentOfMarkerPublicationCadence() {
        val text = source.readText()
        assertTrue(text.contains("CAMERA_FOLLOW_MIN_FRAME_MS = 100L"))
        assertTrue(text.contains("CAMERA_FOLLOW_MIN_FRAME_CALMADO_MS = 500L"))
        assertTrue(text.contains("MARKER_MIN_FRAME_MS = 50L"))
        assertTrue(text.contains("MARKER_MIN_FRAME_CALMADO_MS = 200L"))
        assertTrue(text.contains("publicationIntervalMs = {"))
        assertFalse(text.contains("publicationIntervalMs = { positionController.publicationIntervalMs("))
    }

    @Test
    fun acceptedLocationDefersFollowToInterpolatedMarkerFrames() {
        val text = source.readText()
        val marker = text.substringAfter("private val markerMotionController = MapMarkerMotionController(")
            .substringBefore("private val gpsUpdateCoordinator")
        assertTrue(marker.contains("shouldFollowCamera = { !paused && !isAutoCenterPaused() }"))
        assertTrue(marker.contains("onCameraFrame = { position, bearing, settled -> moverCamaraSiNecesario(position, bearing, settled) }"))
        val tick = text.substringAfter("private fun procesarTickGpsEnMain(")
            .substringBefore("private fun calcularDistanciaDesdeUltimaPosicion")
        assertTrue(tick.contains("val revisionBeforeLocationUpdate = cameraMoveRevision"))
        assertTrue(tick.contains("moverCamaraSiNecesario(nuevaPosicion, ultimoBearing)"))
        assertTrue(tick.indexOf("if (paused) return") <
            tick.indexOf("moverCamaraSiNecesario(nuevaPosicion, ultimoBearing)"))
        assertTrue(tick.contains("cameraFrameHandledOrPending = markerUpdate.cameraFrameHandledOrPending"))
        assertTrue(tick.contains("if (!markerUpdate.cameraFrameHandledOrPending &&"))
    }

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

    @Test
    fun releaseRunsBestEffortCleanupAfterClosingTheController() {
        val text = source.readText()
        val release = text.substringAfter("fun release()")
            .substringBefore("private fun procesarTickGpsEnMain")

        assertTrue(release.contains("released.compareAndSet(false, true)"))
        assertTrue(release.contains("MapCameraReleaseCleanup.run("))
        assertTrue(release.contains("releaseMarkerMotion = { markerMotionController.release() }"))
        assertTrue(release.contains("releaseGpsUpdates = { gpsUpdateCoordinator.release() }"))
        assertTrue(release.contains("clearMapAttachment = { mapAttachment.clear() }"))
        assertTrue(release.contains("clearCameraState = {"))
        assertTrue(release.contains("?.let { throw it }"))
    }

    @Test
    fun gpsUpdatesKeepOneScalarSnapshotForCoalescedDelivery() {
        val text = source.readText()
        val snapshot = text.substringAfter("private data class GpsSnapshot(")
            .substringBefore("\n    )")

        assertTrue(snapshot.contains("val lat: Double"))
        assertTrue(snapshot.contains("val lng: Double"))
        assertTrue(snapshot.contains("val tieneBearing: Boolean"))
        assertTrue(snapshot.contains("val bearingGps: Float"))
        assertTrue(snapshot.contains("val speedMps: Float"))
        assertTrue(text.contains("speedMps = if (location.hasSpeed()) location.speed else 0f"))
        assertTrue(text.contains("MapGpsUpdateCoordinator<GpsSnapshot>("))
        assertFalse(text.contains("Location(location)"))
    }
}

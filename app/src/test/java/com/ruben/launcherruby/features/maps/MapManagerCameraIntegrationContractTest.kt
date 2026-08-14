package com.ruben.launcherruby.features.maps

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MapManagerCameraIntegrationContractTest {

    private val source = File("src/main/java/com/ruben/launcherruby/features/maps/MapManager.kt")
        .readText()

    @Test
    fun pauseCallbackAndReleaseAreOwnedByTheCoordinator() {
        assertTrue(source.contains("private val onAutoCenterPausedChanged: (Boolean) -> Unit = {}"))
        assertTrue(source.contains("onPausedChanged = onAutoCenterPausedChanged"))
        assertTrue(source.contains("uiHandler.removeCallbacks(autoCenterResumeRunnable)"))
        assertTrue(source.contains("autoCenterCoordinator.release()"))
    }

    @Test
    fun cameraUsesProjectionOnlyForReliableMovingBearing() {
        assertTrue(source.contains("headingReliabilityLatch.update"))
        assertTrue(source.contains("ultimoBearing = heading.bearing"))
        assertTrue(source.contains("ultimoBearingEsFiable = heading.isReliable"))
        assertTrue(source.contains("profile.usesDirectionalFollow && ultimoBearingEsFiable"))
    }

    @Test
    fun releaseResetsHeadingReliability() {
        val release = source.substringAfter("fun liberar()")
            .substringBefore("override fun onMapReady")

        assertTrue(release.contains("headingReliabilityLatch.reset()"))
    }

    @Test
    fun initialCameraAndDeadlineResumeRestoreAutomaticCamera() {
        val initialCamera = source.substringAfter("private fun centrarCamaraInicial")
            .substringBefore("private fun centrarEnUbicacionConfigurada")
        val deadlineResume = source.substringAfter("private fun resumeAutoCenterAtDeadline")
            .substringBefore("/**")

        assertTrue(initialCamera.contains("resumeAutoCenter()"))
        assertTrue(initialCamera.contains("actualizarCamaraEnVivo"))
        assertTrue(deadlineResume.contains("miUbicacion?.let { actualizarCamaraEnVivo(it, ultimoBearing) }"))
    }

    @Test
    fun manualCenterResumesBeforeCheckingWhetherLocationIsAvailable() {
        val manualCenter = source.substringAfter("fun centrarEnMiUbicacion()")
            .substringBefore("fun zoomIn()")
        val resumeIndex = manualCenter.indexOf("resumeAutoCenter()")
        val locationCheckIndex = manualCenter.indexOf("miUbicacion?.let")

        assertTrue(resumeIndex >= 0)
        assertTrue(locationCheckIndex >= 0)
        assertTrue(resumeIndex < locationCheckIndex)
    }

    @Test
    fun pendingMarkerCameraFramePreventsSynchronousDestinationFallback() {
        val tick = source.substringAfter("val profile = cameraPolicy.resolve")
            .substringBefore("radarCoordinator.queryIfNeeded")

        assertTrue(tick.contains("val markerUpdate = markerMotionController.update"))
        assertTrue(tick.contains("cameraFrameHandledOrPending = markerUpdate.cameraFrameHandledOrPending"))
        assertTrue(!tick.contains("cameraRevisionBeforeMarkerUpdate"))
        assertTrue(tick.contains("positionController.recordCameraFollowFrame(ahoraMs)"))
        assertTrue(tick.contains("cameraProfileUpdateGate.recordApplied(profile)"))
    }
}

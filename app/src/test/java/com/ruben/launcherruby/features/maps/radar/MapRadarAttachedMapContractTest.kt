package com.ruben.launcherruby.features.maps.radar

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapRadarAttachedMapContractTest {
    private val legacyCoordinator = File(
        "src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarCoordinator.kt"
    )
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/maps/radar/MapRadarOverlayCoordinator.kt"
    ).takeIf(File::exists)?.readText().orEmpty()
    private val overlaySource = File(
        "src/main/java/com/ruben/launcherruby/features/maps/render/RadarOverlayManager.kt"
    ).readText()

    @Test
    fun overlayCoordinatorExposesRenderingOnlyApi() {
        assertFalse(legacyCoordinator.exists())
        assertTrue(source.contains("internal class MapRadarOverlayCoordinator("))
        assertTrue(source.contains("fun attachMap(map: GoogleMap)"))
        assertTrue(source.contains("fun detachMap()"))
        assertTrue(source.contains("fun updateRecords(records: List<RadarRecord>)"))
        assertTrue(source.contains("fun animateNearby(location: Location)"))
        assertTrue(source.contains("fun setDecorativeAnimations(enabled: Boolean)"))
        assertTrue(source.contains("fun release()"))
        assertFalse(source.contains("RadarRepository"))
        assertFalse(source.contains("RadarCacheStore"))
        assertFalse(source.contains("RadarRelevancePolicy"))
        assertFalse(source.contains("queryIfNeeded"))
        assertFalse(source.contains("relevantRadar"))
        assertFalse(overlaySource.contains("fun shouldRefresh("))
        assertFalse(overlaySource.contains("fun radarRelevante("))
        assertFalse(overlaySource.contains("fun activeRadarCount("))
        assertFalse(overlaySource.contains("RadarRelevancePolicy"))
    }

    @Test
    fun lateMapAttachmentRendersLatestImmutableRecords() {
        assertTrue(source.contains("private var latestRecords: List<RadarRecord> = emptyList()"))
        assertTrue(source.contains("latestRecords = records.toList()"))

        val attachBody = source
            .substringAfter("fun attachMap(map: GoogleMap) {")
            .substringBefore("fun detachMap()")
        assertTrue(attachBody.contains("overlayManager.inicializar()"))
        assertTrue(attachBody.contains("overlayManager.actualizar(map, latestRecords)"))
    }

    @Test
    fun recordReplacementRendersOnlyTheNewestSnapshot() {
        val updateBody = source
            .substringAfter("fun updateRecords(records: List<RadarRecord>) {")
            .substringBefore("fun animateNearby(location: Location)")
        assertTrue(updateBody.contains("latestRecords = records.toList()"))
        assertTrue(updateBody.contains("overlayManager.actualizar(map, latestRecords)"))
        assertFalse(updateBody.contains("RadarRuntimeController"))
    }

    @Test
    fun detachmentClearsOverlayCallbacksButRetainsRecords() {
        val detachBody = source
            .substringAfter("fun detachMap() {")
            .substringBefore("fun updateRecords(records: List<RadarRecord>)")
        assertTrue(detachBody.contains("attachedMap = null"))
        assertTrue(detachBody.contains("overlayManager.limpiar()"))
        assertFalse(detachBody.contains("latestRecords = emptyList()"))
        assertTrue(overlaySource.contains("fun limpiar()"))
        assertTrue(overlaySource.contains("cancelarPendientes()"))
    }

    @Test
    fun releaseReleasesOverlayAndInvalidatesFutureRendering() {
        val releaseBody = source
            .substringAfter("fun release() {")
            .substringBefore("private fun")
        assertTrue(releaseBody.contains("released = true"))
        assertTrue(releaseBody.contains("attachedMap = null"))
        assertTrue(releaseBody.contains("overlayManager.liberar()"))
        assertTrue(source.contains("if (released) return"))
    }
}

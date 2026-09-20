package com.ruben.launcherruby.features.maps.radar

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        assertFalse(source.contains("RadarQueryDecision"))
        assertFalse(source.contains("decideRadarQuery"))
        assertFalse(source.contains("networkRadarDiagnostic"))
        assertFalse(overlaySource.contains("fun shouldRefresh("))
        assertFalse(overlaySource.contains("fun radarRelevante("))
        assertFalse(overlaySource.contains("fun activeRadarCount("))
        assertFalse(overlaySource.contains("RadarRelevancePolicy"))
        assertTrue(source.contains("overlayManager.actualizar(map, latestRecords)"))
        assertTrue(source.contains("overlayManager.limpiar()"))
        assertTrue(source.contains("overlayManager.liberar()"))
    }

    @Test
    fun lateMapAttachmentRendersLatestImmutableRecords() {
        val first = radar(1L)
        val mutableRecords = mutableListOf(first)
        val state = MapRadarOverlayState()

        assertNull(state.updateRecords(mutableRecords))
        mutableRecords[0] = radar(2L)

        assertEquals(listOf(first), state.attach())
        assertTrue(state.canAnimate)
    }

    @Test
    fun recordReplacementRendersOnlyTheNewestSnapshot() {
        val state = MapRadarOverlayState()
        assertEquals(emptyList<RadarRecord>(), state.attach())

        assertEquals(listOf(radar(1L)), state.updateRecords(listOf(radar(1L))))
        assertEquals(listOf(radar(2L)), state.updateRecords(listOf(radar(2L))))
    }

    @Test
    fun detachmentClearsOverlayCallbacksButRetainsRecords() {
        val state = MapRadarOverlayState()
        state.updateRecords(listOf(radar(1L)))
        state.attach()

        assertTrue(state.detach())
        assertFalse(state.canAnimate)
        assertNull(state.updateRecords(listOf(radar(2L))))
        assertEquals(listOf(radar(2L)), state.attach())
    }

    @Test
    fun releaseReleasesOverlayAndInvalidatesFutureRendering() {
        val state = MapRadarOverlayState()
        state.attach()

        assertTrue(state.release())
        assertFalse(state.canAnimate)
        assertFalse(state.acceptsUpdates)
        assertFalse(state.release())
        assertFalse(state.detach())
        assertNull(state.updateRecords(listOf(radar(1L))))
        assertNull(state.attach())
    }

    private fun radar(id: Long) = RadarRecord(id, 40.0 + id, -3.0, "Radar $id")
}

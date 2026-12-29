package com.ruben.launcherruby.features.maps.radar

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
        assertTrue(source.contains("fun updateSelection(record: RadarRecord?)"))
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
        assertTrue(source.contains("refreshVisibleRecords(latestRecords, force = true)"))
        assertTrue(source.contains("NearbyRadarDisplayPolicy.select(records, latestLatitude, latestLongitude, active)"))
        assertTrue(source.contains("overlayManager.actualizar(map, selected)"))
        assertTrue(source.contains("overlayManager.limpiar()"))
        assertTrue(source.contains("overlayManager.liberar()"))
    }

    @Test
    fun oneRetainedSnapshotSurvivesDetachAndIsClearedOnRelease() {
        val state = MapRadarOverlayState()
        val incoming = mutableListOf(radar(1L))
        state.updateRecords(incoming)
        incoming.clear()
        val snapshot = state.latestRecords
        assertEquals(listOf(radar(1L)), snapshot)
        assertSame(snapshot, state.attach())
        state.detach()
        assertSame(snapshot, state.latestRecords)
        assertSame(snapshot, state.attach())
        state.release()
        assertTrue(state.latestRecords.isEmpty())
    }

    @Test
    fun lateMapAttachmentRendersLatestImmutableRecords() {
        val first = radar(1L)
        val mutableRecords = mutableListOf(first)
        val state = MapRadarOverlayState()

        assertNull(state.updateRecords(mutableRecords))
        mutableRecords[0] = radar(2L)

        assertEquals(listOf(first), state.attach())
        assertFalse(state.canPublish)
        state.setResumed(true)
        assertTrue(state.canPublish)
    }

    @Test
    fun lateMapAttachmentSelectsOnlyNearestCappedOverlayRecords() {
        val records = (1L..24L).map { id ->
            RadarRecord(id, 40.0 + id * 0.00001, -3.0, "Radar $id")
        }
        val state = MapRadarOverlayState()
        assertNull(state.updateRecords(records))

        val attachedSnapshot = requireNotNull(state.attach())
        val selected = NearbyRadarDisplayPolicy.select(attachedSnapshot, 40.0, -3.0)

        assertEquals(24, attachedSnapshot.size)
        assertEquals(NearbyRadarDisplayPolicy.MAX_VISIBLE_RADARS, selected.size)
        assertEquals((1L..18L).toList(), selected.map(RadarRecord::id))
    }

    @Test
    fun recordReplacementRendersOnlyTheNewestSnapshot() {
        val state = MapRadarOverlayState()
        assertEquals(emptyList<RadarRecord>(), state.attach())
        state.setResumed(true)

        assertEquals(listOf(radar(1L)), state.updateRecords(listOf(radar(1L))))
        assertEquals(listOf(radar(2L)), state.updateRecords(listOf(radar(2L))))
    }

    @Test
    fun detachmentClearsOverlayCallbacksButRetainsRecords() {
        val state = MapRadarOverlayState()
        state.updateRecords(listOf(radar(1L)))
        state.attach()

        assertTrue(state.detach())
        assertFalse(state.canPublish)
        assertNull(state.updateRecords(listOf(radar(2L))))
        assertEquals(listOf(radar(2L)), state.attach())
    }

    @Test
    fun releaseReleasesOverlayAndInvalidatesFutureRendering() {
        val state = MapRadarOverlayState()
        state.attach()

        assertTrue(state.release())
        assertFalse(state.canPublish)
        assertFalse(state.acceptsUpdates)
        assertFalse(state.release())
        assertFalse(state.detach())
        assertNull(state.updateRecords(listOf(radar(1L))))
        assertNull(state.attach())
    }

    @Test fun pausedReplacementIsRetainedWithoutPublicationUntilResume() {
        val state = MapRadarOverlayState()
        state.attach()
        state.setResumed(true)
        assertEquals(listOf(radar(1L)), state.updateRecords(listOf(radar(1L))))
        state.setResumed(false)
        assertNull(state.updateRecords(listOf(radar(2L))))
        assertFalse(state.canPublish)
        assertEquals(listOf(radar(2L)), state.latestRecords)
        state.setResumed(true)
        assertTrue(state.canPublish)
        assertEquals(listOf(radar(2L)), state.latestRecords)
    }

    private fun radar(id: Long) = RadarRecord(id, 40.0 + id, -3.0, "Radar $id")

    @Test fun pausedOverlayCannotAnimateEvenWhenPreferenceChangesOrMapAttachesLate() {
        val state = MapRadarOverlayState()
        state.setDecorativeAnimations(true)
        state.attach()
        assertFalse(state.canRunDecorativeMotion)
        state.setResumed(true)
        assertTrue(state.canRunDecorativeMotion)
        state.setResumed(false)
        state.setDecorativeAnimations(false)
        state.setDecorativeAnimations(true)
        assertFalse(state.canRunDecorativeMotion)
        state.setResumed(true)
        assertTrue(state.canRunDecorativeMotion)
    }

    @Test fun resumePreservesDisabledPreferenceAndReleaseCannotReenableMotion() {
        val state = MapRadarOverlayState()
        state.attach()
        state.setResumed(true)
        state.setDecorativeAnimations(true)
        state.setResumed(false)
        state.setDecorativeAnimations(false)
        state.setResumed(true)
        assertFalse(state.canRunDecorativeMotion)
        state.setDecorativeAnimations(true)
        assertTrue(state.canRunDecorativeMotion)
        state.detach()
        assertFalse(state.canRunDecorativeMotion)
        state.attach()
        assertTrue(state.canRunDecorativeMotion)
        state.release()
        state.setResumed(true)
        state.setDecorativeAnimations(true)
        assertFalse(state.canRunDecorativeMotion)
    }
}

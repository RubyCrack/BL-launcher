package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.ui.views.SafeRouteLogBadgeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePerformanceSafetyControllerTest {

    private val renderer = FakeRenderer()
    private val controller = HomePerformanceSafetyController(renderer = renderer)

    @Test
    fun latestInputsAreRenderedWhenSafetyBecomesActive() {
        controller.onRange(420)
        controller.onMapSafetyState(STATE_WITH_RADAR)

        assertTrue(renderer.snapshots.isEmpty())

        controller.applyMode(safety = true, showSpeed = true)

        assertTrue(controller.isActive)
        assertEquals(listOf(Mode(active = true, showSpeed = true)), renderer.modes)
        assertEquals(420, renderer.snapshots.single().rangeKm)
        assertEquals("RADAR", renderer.snapshots.single().radarTitle)
    }

    @Test
    fun identicalInputDoesNotRenderAgain() {
        controller.applyMode(safety = true, showSpeed = false)
        renderer.snapshots.clear()

        val activeBadge = SafeRouteLogBadgeState.resolve(canLogActive = true, perfLogActive = false, fpsLogActive = false)
        controller.onMapSafetyState(STATE_WITH_RADAR)
        controller.onMapSafetyState(STATE_WITH_RADAR.copy())
        controller.onRange(300)
        controller.onRange(300)
        controller.onRecordingBadge(activeBadge)
        controller.onRecordingBadge(activeBadge.copy())

        assertEquals(3, renderer.snapshots.size)
    }

    @Test
    fun recordingBadgeIsForwardedToSnapshot() {
        controller.applyMode(safety = true, showSpeed = false)
        val badge = SafeRouteLogBadgeState.resolve(canLogActive = false, perfLogActive = true, fpsLogActive = true)

        controller.onRecordingBadge(badge)

        assertEquals(badge, renderer.snapshots.last().recordingBadge)
    }

    @Test
    fun radarStatusIsForwardedToTheSafetySnapshot() {
        controller.applyMode(safety = true, showSpeed = false)

        controller.onMapSafetyState(
            MapSafetyState.State(radarStatus = RadarRuntimeStatus.SEARCHING)
        )

        assertEquals(RadarRuntimeStatus.SEARCHING, renderer.snapshots.last().radarStatus)
    }

    @Test
    fun reactivatingSafetyRendersTheSameLatestSnapshotAgain() {
        controller.onRange(420)
        controller.onMapSafetyState(STATE_WITH_RADAR)
        controller.applyMode(safety = true, showSpeed = false)

        controller.applyMode(safety = false, showSpeed = false)
        controller.applyMode(safety = true, showSpeed = false)

        assertEquals(2, renderer.snapshots.size)
        assertEquals(renderer.snapshots.first(), renderer.snapshots.last())
    }

    @Test
    fun clearDeactivatesAndDropsRetainedPresentationState() {
        controller.onRange(420)
        controller.onMapSafetyState(STATE_WITH_RADAR)
        controller.applyMode(safety = true, showSpeed = false)

        controller.clear()

        assertFalse(controller.isActive)
        controller.applyMode(safety = true, showSpeed = false)
        assertEquals(HomePerformanceSafetyController.Snapshot(), renderer.snapshots.last())
    }

    private class FakeRenderer : HomePerformanceSafetyController.Renderer {
        val modes = mutableListOf<Mode>()
        val snapshots = mutableListOf<HomePerformanceSafetyController.Snapshot>()

        override fun setMode(active: Boolean, showSpeed: Boolean) {
            modes += Mode(active, showSpeed)
        }

        override fun render(snapshot: HomePerformanceSafetyController.Snapshot) {
            snapshots += snapshot
        }
    }

    private data class Mode(val active: Boolean, val showSpeed: Boolean)

    private companion object {
        val STATE_WITH_RADAR = MapSafetyState.State(
            radar = MapSafetyState.RadarInfo(
                title = "RADAR",
                distanceText = "300 m",
                ahead = true
            ),
            radarStatus = RadarRuntimeStatus.READY
        )
    }
}

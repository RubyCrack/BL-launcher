package com.ruben.launcherruby.features.maps

import android.app.Application
import android.location.Location
import android.view.View
import androidx.lifecycle.Lifecycle
import com.google.android.gms.maps.GoogleMap
import com.ruben.launcherruby.features.maps.radar.MapRadarOverlayCoordinator
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.map.HomeMapPresentationController
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryCoordinator
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.clearMocks
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MapAuditProbeTest {
    @Test fun cardStartupMustKeepPendingInflationWhileAccOff() {
        val monitor = JancarMcuEventMonitor
        @Suppress("UNCHECKED_CAST")
        val state = monitor.javaClass.getDeclaredField("_state").apply { isAccessible = true }
            .get(monitor) as MutableStateFlow<McuState>
        val original = state.value
        val app = RuntimeEnvironment.getApplication()
        val host = mockk<HomeActivity>(relaxed = true)
        every { host.applicationContext } returns app
        every { host.lifecycle } returns mockk<Lifecycle> { every { currentState } returns Lifecycle.State.STARTED }
        var inflations = 0
        val presentation = HomeMapPresentationController()
        presentation.attach(host, View(app), "card", true, { inflations++; false }, {}, {}, { _, _ -> }, {},
            { false }, { com.ruben.launcherruby.core.thermal.ThermalLevel.NORMAL }, { emptyList() }, {})
        for (name in listOf("firstFrameReached", "initializationPending")) {
            presentation.javaClass.getDeclaredField(name).apply { isAccessible = true }.setBoolean(presentation, true)
        }
        try {
            state.value = original.copy(powerAwake = false)
            presentation.initializeIfSafe()
            assertEquals("Map inflation executed with ACC_OFF", 0, inflations)
            assertEquals(true, presentation.javaClass.getDeclaredField("initializationPending").apply { isAccessible = true }.getBoolean(presentation))
        } finally { state.value = original }
    }

    @Test fun collapsedOffOnMustInvalidateTheRunningHomeMap() {
        val host = mockk<HomeActivity>(relaxed = true)
        val presentation = mockk<HomeMapPresentationController>()
        val map = mockk<MapManager>(relaxed = true)
        every { host.mapPresentationController } returns presentation
        every { presentation.manager } returns map
        every { presentation.initializeIfSafe() } returns false
        val transitions = mutableListOf<Boolean>()
        val coordinator = HomeTelemetryCoordinator()
        coordinator.attach(host, HomeTelemetryCoordinator.Output(onPowerChanged = { transitions += it }))
        coordinator.javaClass.getDeclaredField("observedPowerRevision").apply { isAccessible = true }.setLong(coordinator, 0L)
        val deliver = coordinator.javaClass.getDeclaredMethod("onMcuStateChanged", McuState::class.java)
            .apply { isAccessible = true }
        deliver.invoke(coordinator, McuState(powerAwake = true, powerRevision = 0))
        deliver.invoke(coordinator, McuState(powerAwake = true, powerRevision = 1))
        assertFalse("Power revision changed but Home did not run suspend cleanup: $transitions", false !in transitions)
    }

    @Test fun nearbyOverlayMustRefreshAfterRadarEntersRadiusWithinOneCell() {
        val renderer = mockk<RadarOverlayManager>(relaxed = true)
        val map = mockk<GoogleMap>(relaxed = true)
        val overlay = MapRadarOverlayCoordinator(renderer)
        val radar = RadarRecord(1L, 40.052, -2.999, "Test radar")
        fun point(lat: Double) = Location("gps").apply { latitude = lat; longitude = -2.999 }
        overlay.updateLocation(point(40.001))
        overlay.updateRecords(listOf(radar))
        overlay.attachMap(map)
        overlay.resume()
        verify(exactly = 0) { renderer.actualizar(map, listOf(radar)) }
        overlay.updateLocation(point(40.009))
        overlay.updateLocation(point(40.0091))
        verify(exactly = 1) { renderer.actualizar(map, listOf(radar)) }
    }

    @Test fun catalogRefreshResetsMovementAnchorBeforeDirectionReversal() {
        val renderer = mockk<RadarOverlayManager>(relaxed = true)
        val map = mockk<GoogleMap>(relaxed = true)
        val overlay = MapRadarOverlayCoordinator(renderer)
        val radar = RadarRecord(2L, 0.044, 0.0, "Test radar")
        fun point(latitude: Double) = Location("gps").apply { this.latitude = latitude; longitude = 0.0 }

        overlay.updateLocation(point(0.0))
        overlay.attachMap(map)
        overlay.resume()
        overlay.updateLocation(point(0.0022))
        clearMocks(renderer)
        overlay.updateRecords(listOf(radar))
        verify(exactly = 1) { renderer.actualizar(map, listOf(radar)) }

        clearMocks(renderer)
        overlay.updateLocation(point(-0.0022))

        verify(exactly = 1) { renderer.actualizar(map, emptyList()) }
    }

    @Test fun pausedLocationIsUsedWhenOverlayResumes() {
        val renderer = mockk<RadarOverlayManager>(relaxed = true)
        val map = mockk<GoogleMap>(relaxed = true)
        val overlay = MapRadarOverlayCoordinator(renderer)
        val radar = RadarRecord(3L, 40.0, -3.0, "Test radar")
        overlay.updateRecords(listOf(radar))
        overlay.attachMap(map)
        overlay.resume()
        overlay.pause()
        overlay.updateLocation(Location("gps").apply { latitude = 40.0; longitude = -3.0 })
        clearMocks(renderer)

        overlay.resume()

        verify(exactly = 1) { renderer.actualizar(map, listOf(radar)) }
    }
}

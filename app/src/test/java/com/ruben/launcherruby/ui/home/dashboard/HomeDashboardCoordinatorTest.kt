package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.views.SafeRouteView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class HomeDashboardCoordinatorTest {
    @Test fun presentationReplacementPreservesTheHostAndTripWithoutDetachingRuntime() {
        val coordinator = HomeDashboardCoordinator()
        val home = home()
        var runtimeDetaches = 0
        coordinator.attach(home, HomeDashboardCoordinator.Output(onDetach = { runtimeDetaches++ }))
        val trip = coordinator.tripComputer
        coordinator.cacheUltimoReloj = "12:00"
        coordinator.artworkDominantColor = 123
        coordinator.graphicsQualityAtLastResume = "standard"
        coordinator.startupPresentationOwner = com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationOwner.DECORATIVE
        coordinator.clearPresentation()
        assertEquals(0, runtimeDetaches)
        assertTrue(coordinator.isAttached)
        assertFalse(coordinator.detached)
        assertFalse(coordinator.destructionPrepared)
        assertSame(trip, coordinator.tripComputer)
        assertNull(coordinator.cacheUltimoReloj)
        assertNull(coordinator.artworkDominantColor)
        assertNull(coordinator.graphicsQualityAtLastResume)
        assertTrue(coordinator.isStartupMotionAllowed())
        coordinator.attach(home)
        coordinator.detach()
    }
    @Test fun sweepCompletionRestoresTheCurrentSnapshotWithoutANewCanEmission() {
        val home = home()
        val readings = MutableStateFlow(TelemetryUiState(rpm = 800, rpmText = "800", speed = 0))
        val model = mockk<HomeViewModel>(relaxed = true) {
            every { telemetryUiState } returns readings
        }
        every { home.viewModel } returns model
        val coordinator = HomeDashboardCoordinator { 100L }
        coordinator.attach(home)
        val dashboard = RecordingDashboard()
        setField(coordinator, "activeDashboard", dashboard)
        @Suppress("UNCHECKED_CAST")
        val complete = field(coordinator.needleSweepController, "onCompleted") as () -> Unit
        complete()
        assertSame(readings.value, dashboard.lastTelemetry)
        assertEquals(0, dashboard.syntheticWrites)
        readings.value = readings.value.copy(rpm = 1200, rpmText = "1200", speed = 1)
        complete()
        assertSame(readings.value, dashboard.lastTelemetry)
        assertEquals(0, dashboard.syntheticWrites)
    }

    @Test fun eachNewSafeRouteStartsWithTheCurrentThermalBudget() {
        val previous = LauncherEventBus.health.value
        try {
            LauncherEventBus.updateThermal(ThermalLevel.HOT, 85)
            val assignRoute = listOf<(HomeViews, SafeRouteView) -> Unit>(
                { views, route -> views.safeRouteViewCard = route },
                { views, route -> views.safeRouteViewClassic = route },
                { views, route -> views.safeRouteViewPerformance = route }
            )
            for (assign in assignRoute) {
                val home = home()
                val route = mockk<SafeRouteView>(relaxed = true)
                assign(home.views, route)
                val coordinator = HomeDashboardCoordinator()
                coordinator.attach(home)
                setField(coordinator, "activeDashboard", RecordingDashboard())

                coordinator.initViews()

                verify(exactly = 1) {
                    route.setThermalLevel(ThermalLevel.HOT)
                    route.setMotionActive(false)
                }
            }
        } finally {
            LauncherEventBus.updateThermal(previous.thermalLevel, previous.thermalTempC)
        }
    }

    @Test fun attachIsLazyAndCannotReplaceOrReuseTheHost() {
        val home = home()
        val coordinator = HomeDashboardCoordinator()
        coordinator.attach(home)
        coordinator.attach(home)
        assertSame(home, field(coordinator, "activity"))
        assertSame(home.views, field(coordinator, "viewRefs"))
        controllerFields().forEach { assertNull(it, field(coordinator, it)) }
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home()) }
        coordinator.detach()
        assertDetached(coordinator)
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home) }
    }

    @Test fun detachInvokesTheRuntimeOwnerBeforeDroppingVisualReferences() {
        val coordinator = HomeDashboardCoordinator()
        val home = home()
        val parent = Job()
        val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob(parent))
        val observer = scope.launch { awaitCancellation() }
        var cleanupCalls = 0
        coordinator.attach(home, HomeDashboardCoordinator.Output(onDetach = {
            cleanupCalls++
            assertTrue(coordinator.destructionPrepared)
            assertSame(home, field(coordinator, "activity"))
            scope.cancel()
        }))
        coordinator.detach()
        assertTrue(observer.isCancelled)
        assertFalse(scope.isActive)
        assertTrue(parent.isActive)
        assertEquals(1, cleanupCalls)
        assertDetached(coordinator)
        coordinator.detach()
        assertEquals(1, cleanupCalls)
        parent.cancel()
    }

    @Test fun failingRuntimeCleanupStillReleasesEveryVisualReference() {
        val coordinator = HomeDashboardCoordinator()
        coordinator.attach(home(), HomeDashboardCoordinator.Output(onDetach = { error("Injected runtime cleanup failure") }))
        assertThrows(IllegalStateException::class.java) { coordinator.detach() }
        assertDetached(coordinator)
        coordinator.detach()
    }

    @Test fun detachOfUnboundPresentationIsIdempotentAndCreatesNoControllers() {
        val coordinator = HomeDashboardCoordinator()
        coordinator.detach()
        coordinator.detach()
        assertDetached(coordinator)
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home()) }
    }

    @Test fun preparingDestructionDoesNotCreateLazyControllersAndIsIdempotent() {
        val coordinator = HomeDashboardCoordinator()
        coordinator.attach(home())
        coordinator.prepareDestroy()
        coordinator.prepareDestroy()
        assertTrue(coordinator.destructionPrepared)
        assertTrue(coordinator.isAttached)
        controllerFields().forEach { assertNull(it, field(coordinator, it)) }
        coordinator.detach()
        assertDetached(coordinator)
    }

    @Test fun classicMusicCardTracksPresentationAndPhoneVisibilityAndForwardsMusicChanges() {
        val card = mockk<com.google.android.material.card.MaterialCardView>(relaxed = true)
        var presentationVisibility = android.view.View.VISIBLE
        val presentation = mockk<android.widget.FrameLayout>(relaxed = true) {
            every { visibility } answers { presentationVisibility }
            every { visibility = any() } answers { presentationVisibility = firstArg() }
        }
        val widget = mockk<android.view.View>(relaxed = true)
        val phone = mockk<android.view.View>(relaxed = true) {
            every { visibility } returns android.view.View.GONE
        }
        val binding = mockk<com.ruben.launcherruby.databinding.ActivityHomeBinding>(relaxed = true).also { b ->
            com.ruben.launcherruby.databinding.ActivityHomeBinding::class.java.getDeclaredField("classicMusicCard")
                .apply { isAccessible = true }.set(b, card)
            com.ruben.launcherruby.databinding.ActivityHomeBinding::class.java.getDeclaredField("classicMusicPresentation")
                .apply { isAccessible = true }.set(b, presentation)
        }
        val classic = mockk<HomeClassicDashboardController>(relaxed = true) {
            every { this@mockk.binding } returns binding
        }
        var showMusic = false
        val home = home()
        every { home.prefsCache.showMusicWidget } answers { showMusic }
        home.views.musicWidget = widget
        home.views.musicBackdropHost = presentation
        home.views.phoneWidget = phone
        var musicChanged = 0
        val events = mutableListOf<String>()
        every { card.visibility = any() } answers { events += "card:${firstArg<Int>()}" }
        val coordinator = HomeDashboardCoordinator().apply {
            attach(home, HomeDashboardCoordinator.Output(onMusicVisibilityChanged = {
                events += "musicChanged"
                musicChanged++
            }))
        }
        HomeDashboardCoordinator::class.java.getDeclaredField("activeDashboard")
            .apply { isAccessible = true }.set(coordinator, classic)
        val phoneController = coordinator.phoneCardController
        @Suppress("UNCHECKED_CAST")
        val musicProvider = field(phoneController, "musicWidgetProvider") as () -> android.view.View?
        assertSame(presentation, musicProvider())

        phoneController.refreshVisibility()
        assertEquals("card:${android.view.View.GONE}", events.first())
        assertEquals(android.view.View.GONE, presentationVisibility)

        // Card must become VISIBLE BEFORE onMusicVisibilityChanged runs.
        events.clear()
        showMusic = true
        phoneController.refreshVisibility()
        val cardVisibleIdx = events.indexOf("card:${android.view.View.VISIBLE}")
        val musicChangedIdx = events.indexOf("musicChanged")
        assertTrue("card must become VISIBLE before onMusicVisibilityChanged: $events",
            cardVisibleIdx >= 0 && musicChangedIdx > cardVisibleIdx)
        assertEquals(2, musicChanged)
    }

    @Test fun phoneCardUsesPowerAwakeAndOutputThermalInsteadOfEventBus() {
        val powerField = com.ruben.launcherruby.utils.JancarMcuEventMonitor::class.java
            .getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val power = powerField.get(com.ruben.launcherruby.utils.JancarMcuEventMonitor)
            as MutableStateFlow<com.ruben.launcherruby.utils.McuState>
        val previousPower = power.value
        val previousHealth = LauncherEventBus.health.value
        try {
            val home = home()
            every { home.prefsCache.motion } returns com.ruben.launcherruby.core.theme.MotionSettingsManager.presetConfig(
                com.ruben.launcherruby.core.theme.MotionSettingsManager.MODE_HIGH
            )
            var currentThermal = ThermalLevel.HOT
            val coordinator = HomeDashboardCoordinator()
            coordinator.startupPresentationOwner = com.ruben.launcherruby.ui.home.startup.HomeStartupPresentationOwner.DECORATIVE
            coordinator.attach(home, HomeDashboardCoordinator.Output(thermalLevel = { currentThermal }))
            LauncherEventBus.updateThermal(ThermalLevel.NORMAL, 40)

            val phoneController = coordinator.phoneCardController
            @Suppress("UNCHECKED_CAST")
            val motionProvider = field(phoneController, "motionAmbientProvider") as () -> Boolean
            @Suppress("UNCHECKED_CAST")
            val thermalProvider = field(phoneController, "thermalLevelProvider") as () -> ThermalLevel

            power.value = previousPower.copy(powerAwake = true, accActive = true, reverseActive = false)
            assertTrue(motionProvider())
            assertEquals(ThermalLevel.HOT, thermalProvider())

            power.value = previousPower.copy(powerAwake = false, accActive = false, reverseActive = false)
            assertFalse(motionProvider())
            currentThermal = ThermalLevel.WARM
            assertEquals(ThermalLevel.WARM, thermalProvider())
        } finally {
            power.value = previousPower
            LauncherEventBus.updateThermal(previousHealth.thermalLevel, previousHealth.thermalTempC)
        }
    }

    @Test fun reverseExitResumesMapOnlyWhenPowerAwakeAndHostResumed() {
        val powerField = com.ruben.launcherruby.utils.JancarMcuEventMonitor::class.java
            .getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val power = powerField.get(com.ruben.launcherruby.utils.JancarMcuEventMonitor)
            as MutableStateFlow<com.ruben.launcherruby.utils.McuState>
        val previous = power.value
        try {
            val home = home()
            val map = mockk<com.ruben.launcherruby.ui.home.map.HomeMapPresentationController>(relaxed = true)
            every { home.mapPresentationController } returns map
            var currentLifecycle = androidx.lifecycle.Lifecycle.State.STARTED
            val lifecycle = mockk<androidx.lifecycle.Lifecycle>(relaxed = true) {
                every { currentState } answers { currentLifecycle }
            }
            every { home.lifecycle } returns lifecycle
            var hostResumed = false
            val coordinator = HomeDashboardCoordinator()
            coordinator.attach(home, HomeDashboardCoordinator.Output(hostResumed = { hostResumed }))

            power.value = previous.copy(powerAwake = false, accActive = false)
            currentLifecycle = androidx.lifecycle.Lifecycle.State.RESUMED
            hostResumed = true
            coordinator.aplicarEstadoMarchaAtras(false)
            verify(exactly = 0) { map.resumePresentation() }

            power.value = previous.copy(powerAwake = true, accActive = true)
            hostResumed = false
            coordinator.aplicarEstadoMarchaAtras(false)
            verify(exactly = 0) { map.resumePresentation() }

            hostResumed = true
            currentLifecycle = androidx.lifecycle.Lifecycle.State.STARTED
            coordinator.aplicarEstadoMarchaAtras(false)
            verify(exactly = 0) { map.resumePresentation() }

            currentLifecycle = androidx.lifecycle.Lifecycle.State.RESUMED
            coordinator.aplicarEstadoMarchaAtras(false)
            verify(exactly = 1) { map.resumePresentation() }
        } finally {
            power.value = previous
        }
    }

    private fun assertDetached(coordinator: HomeDashboardCoordinator) {
        (controllerFields() + listOf("activity", "viewRefs", "cruisePanel", "output", "activeDashboard")).forEach { assertNull(it, field(coordinator, it)) }
        assertTrue((field(coordinator, "accentViews") as List<*>).isEmpty())
        assertTrue(field(coordinator, "detached") as Boolean)
    }

    private fun controllerFields() = HomeDashboardCoordinator::class.java.declaredFields
        .filter { it.name.endsWith("Ref") && it.name != "viewRefs" }.map { it.name }

    private fun home(): HomeActivity {
        val viewsInstance = HomeViews()
        return mockk(relaxed = true) {
            every { views } returns viewsInstance
        }
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun setField(target: Any, name: String, value: Any) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    private class RecordingDashboard : HomeDashboardPresentation {
        override val dashboardType = "card"
        override val frameSection = "card"
        override val root: android.view.View get() = error("No Android views in this test")
        var lastTelemetry: TelemetryUiState? = null
        var syntheticWrites = 0
        override fun bindShell() {}
        override fun renderTelemetry(state: TelemetryUiState, nowMs: Long) { lastTelemetry = state }
        override fun renderWeather(state: WeatherUiState) {}
        override fun onGpsSpeed(speedKmh: Int?) {}
        override fun setSpeedUnit(inKm: Boolean) {}
        override fun renderSweep(rpm: Int, speed: Int?) { syntheticWrites++ }
    }
}

package com.ruben.launcherruby.ui.home.telemetry

import android.Manifest
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.ui.home.map.FusionTickerScheduler
import com.ruben.launcherruby.ui.home.map.HomeLocationStatusController
import com.ruben.launcherruby.ui.home.map.HomeMapFusionController
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeTelemetryCoordinatorTest {
    @Test fun failedPowerOutputStillStopsFusionOnAccOff() {
        val coordinator = HomeTelemetryCoordinator()
        val presentation = com.ruben.launcherruby.ui.home.map.HomeMapPresentationController()
        val home = mockk<HomeActivity>(relaxed = true) {
            every { mapPresentationController } returns presentation
        }
        coordinator.attach(home, HomeTelemetryCoordinator.Output(onPowerChanged = { error("Output failed") }))
        val ticker = RecordingTicker()
        setField(coordinator, "fusionController", fusion(ticker))
        io.mockk.mockkStatic(android.util.Log::class)
        io.mockk.every { android.util.Log.w(any(), any<String>(), any<Throwable>()) } returns 0
        try {
            coordinator.javaClass.getDeclaredMethod("onMcuStateChanged", McuState::class.java)
                .apply { isAccessible = true }.invoke(coordinator, McuState(powerAwake = false))
            assertEquals(1, ticker.removals)
        } finally {
            coordinator.detach()
            io.mockk.unmockkStatic(android.util.Log::class)
        }
    }

    @Test fun powerOutputForwardsOnlyTransitionsAndStopsAfterDetach() {
        val coordinator = HomeTelemetryCoordinator()
        val presentation = com.ruben.launcherruby.ui.home.map.HomeMapPresentationController()
        val home = mockk<HomeActivity>(relaxed = true) {
            every { mapPresentationController } returns presentation
        }
        val received = mutableListOf<Boolean>()
        coordinator.attach(home, HomeTelemetryCoordinator.Output(onPowerChanged = { received += it }))
        val method = coordinator.javaClass.getDeclaredMethod("onMcuStateChanged", McuState::class.java)
            .apply { isAccessible = true }
        method.invoke(coordinator, McuState(powerAwake = false))
        method.invoke(coordinator, McuState(powerAwake = false, brakeActive = true))
        method.invoke(coordinator, McuState(powerAwake = true))
        assertEquals(listOf(false, true), received)
        coordinator.detach()
        method.invoke(coordinator, McuState(powerAwake = false))
        assertEquals(listOf(false, true), received)
    }

    @Test fun failedMapPauseStillStopsTheFusionTickerOnAccOff() {
        val coordinator = HomeTelemetryCoordinator()
        val presentation = com.ruben.launcherruby.ui.home.map.HomeMapPresentationController()
        val manager = io.mockk.mockk<com.ruben.launcherruby.features.maps.MapManager>(relaxed = true)
        io.mockk.every { manager.pausar() } throws IllegalStateException("SDK pause failed")
        setField(presentation, "manager", manager)
        val home = mockk<HomeActivity>(relaxed = true) {
            every { mapPresentationController } returns presentation
        }
        coordinator.attach(home)
        val ticker = RecordingTicker()
        setField(coordinator, "fusionController", fusion(ticker))
        io.mockk.mockkStatic(android.util.Log::class)
        io.mockk.every { android.util.Log.w(any(), any<String>(), any<Throwable>()) } returns 0
        try {
            coordinator.javaClass.getDeclaredMethod("onMcuStateChanged", McuState::class.java)
                .apply { isAccessible = true }.invoke(coordinator, McuState(powerAwake = false))
            assertEquals(1, ticker.removals)
        } finally {
            coordinator.detach()
            io.mockk.unmockkStatic(android.util.Log::class)
        }
    }

    @Test fun accOffPausesTheAttachedMapWithoutWaitingForActivityPause() {
        val coordinator = HomeTelemetryCoordinator()
        val presentation = com.ruben.launcherruby.ui.home.map.HomeMapPresentationController()
        val manager = io.mockk.mockk<com.ruben.launcherruby.features.maps.MapManager>(relaxed = true)
        setField(presentation, "manager", manager)
        val home = mockk<HomeActivity>(relaxed = true) {
            every { mapPresentationController } returns presentation
        }
        coordinator.attach(home)
        val method = coordinator.javaClass.getDeclaredMethod("onMcuStateChanged", McuState::class.java)
            .apply { isAccessible = true }
        method.invoke(coordinator, McuState(powerAwake = false))
        io.mockk.verify(exactly = 1) { manager.pausar() }
        coordinator.detach()
    }

    @Test fun accOffStopsExistingSensorsWithoutStartingMissingControllers() {
        val coordinator = HomeTelemetryCoordinator()
        val presentation = com.ruben.launcherruby.ui.home.map.HomeMapPresentationController()
        val home = mockk<HomeActivity>(relaxed = true) {
            every { mapPresentationController } returns presentation
        }
        coordinator.attach(home)
        val ticker = RecordingTicker()
        setField(coordinator, "fusionController", fusion(ticker))
        val method = coordinator.javaClass.getDeclaredMethod("onMcuStateChanged", McuState::class.java)
            .apply { isAccessible = true }
        method.invoke(coordinator, McuState(powerAwake = false))
        assertEquals(1, ticker.removals)
        assertNull(field(coordinator, "locationController"))
        coordinator.startSensors()
        assertNull(field(coordinator, "locationController"))
        coordinator.detach()
    }

    @Test fun accOffRejectsQueuedGpsBeforeCleanupAndAcceptsFreshSpeedAfterWake() = runTest {
        verifyGpsPowerTransition(deliverOffBeforeWake = true)
    }

    @Test fun conflatedOffOnRejectsQueuedGpsAndReplacesTheListener() = runTest {
        verifyGpsPowerTransition(deliverOffBeforeWake = false)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.verifyGpsPowerTransition(deliverOffBeforeWake: Boolean) {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val locations = shadowOf(context.getSystemService(LocationManager::class.java))
        locations.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val home = mockk<HomeActivity>(relaxed = true) {
            every { profilePrefs } returns ProfilePrefsManager(context)
        }
        @Suppress("UNCHECKED_CAST")
        val power = field(JancarMcuEventMonitor, "_state") as MutableStateFlow<McuState>
        @Suppress("UNCHECKED_CAST")
        val health = field(LauncherEventBus, "_health") as MutableStateFlow<LauncherEventBus.HealthState>
        val savedPower = power.value
        val savedHealth = health.value
        val savedDrivingGps = field(DrivingActionSignals, "gps")
        val speeds = mutableListOf<Int?>()
        val controller = HomeLocationStatusController(
            context, context.getSharedPreferences("gps-power-transition", Context.MODE_PRIVATE),
            { false }, { speeds += it }, {}, {}, {}, {},
            registerGnss = { _, _, _ -> false }, sendAgpsCommand = { _, _ -> }
        )
        fun fix(speedMps: Float): Location {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            return Location(LocationManager.GPS_PROVIDER).apply {
                speed = speedMps
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
        }
        power.value = McuState()
        health.value = savedHealth.copy(lastGpsFixAtMs = 0L)
        val coordinator = HomeTelemetryCoordinator()
        try {
            coordinator.attach(home)
            setField(coordinator, "locationController", controller)
            coordinator.observeMcu(backgroundScope)
            runCurrent()
            coordinator.startSensors()
            val retired = locations.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).single()
            retired.onLocationChanged(fix(10f))
            assertEquals(36, speeds.last())
            val acceptedHealth = health.value

            power.value = JancarMcuEventMonitor.applyPowerSignal(power.value, false)
            if (!deliverOffBeforeWake) power.value = JancarMcuEventMonitor.applyPowerSignal(power.value, true)
            retired.onLocationChanged(fix(20f))
            assertEquals("A queued callback must not publish after the power boundary", 36, speeds.last())
            assertEquals(acceptedHealth, health.value)
            runCurrent()
            assertNull(speeds.last())
            if (deliverOffBeforeWake) {
                power.value = JancarMcuEventMonitor.applyPowerSignal(power.value, true)
                runCurrent()
            }

            val restarted = locations.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).single { it !== retired }
            retired.onLocationChanged(fix(20f))
            assertNull(speeds.last())
            restarted.onLocationChanged(fix(15f))
            assertEquals(54, speeds.last())
        } finally {
            coordinator.detach()
            health.value = savedHealth
            power.value = savedPower
            setField(DrivingActionSignals, "gps", savedDrivingGps)
        }
    }

    @Test fun attachIsLazyAndRejectsReplacingTheHost() {
        val coordinator = HomeTelemetryCoordinator()
        val home = mockk<HomeActivity>(relaxed = true)
        coordinator.attach(home)
        coordinator.attach(home)
        assertSame(home, field(coordinator, "activity"))
        resourceFields.forEach { assertNull(it, field(coordinator, it)) }
        assertThrows(IllegalStateException::class.java) { coordinator.attach(mockk<HomeActivity>(relaxed = true)) }
        assertSame(home, field(coordinator, "activity"))
        coordinator.detach()
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home) }
    }

    @Test fun detachCancelsSubscriptionsBeforeReleasingTheHost() {
        val coordinator = HomeTelemetryCoordinator()
        val home = mockk<HomeActivity>(relaxed = true)
        coordinator.attach(home)
        coordinator.updateReverseSnapshot(true)
        val jobs = listOf(Job(), Job(), Job())
        jobs.forEach { job ->
            job.invokeOnCompletion { assertSame(home, field(coordinator, "activity")) }
        }
        listOf("telemetryObserver", "mcuObserver", "radarObserver").zip(jobs).forEach { (name, job) ->
            setField(coordinator, name, job)
        }
        val ticker = RecordingTicker()
        setField(coordinator, "fusionController", fusion(ticker))
        setField(coordinator, "budgetController", budget())
        setField(coordinator, "safetyController", HomeHmiSafetyController(mockk(relaxed = true), updateThermalPerformance = { _, _, _ -> }))

        coordinator.detach()
        jobs.forEach { assertTrue(it.isCancelled) }
        assertEquals(1, ticker.removals)
        assertDetached(coordinator)
        coordinator.detach()
        assertEquals(1, ticker.removals)
    }

    @Test fun failedTickerCleanupStillDropsAllOwnedReferences() {
        val coordinator = HomeTelemetryCoordinator()
        val home = mockk<HomeActivity>(relaxed = true)
        coordinator.attach(home)
        val ticker = RecordingTicker(fail = true)
        setField(coordinator, "fusionController", fusion(ticker))
        setField(coordinator, "budgetController", budget())
        setField(coordinator, "safetyController", HomeHmiSafetyController(mockk(relaxed = true), updateThermalPerformance = { _, _, _ -> }))
        val observer = Job()
        setField(coordinator, "telemetryObserver", observer)

        assertThrows(IllegalStateException::class.java) { coordinator.detach() }
        assertTrue(observer.isCancelled)
        assertDetached(coordinator)
        coordinator.detach()
        assertEquals(1, ticker.removals)
    }

    @Test fun stopSensorsDoesNotInitializeMissingControllers() {
        val coordinator = HomeTelemetryCoordinator()
        coordinator.attach(mockk<HomeActivity>(relaxed = true))
        coordinator.stopSensors()
        resourceFields.forEach { assertNull(it, field(coordinator, it)) }
        coordinator.detach()
        coordinator.stopSensors()
        assertDetached(coordinator)
    }

    @Test fun stopSensorsReportsTickerFailureAndLeavesCleanupRetriable() {
        val coordinator = HomeTelemetryCoordinator()
        coordinator.attach(mockk<HomeActivity>(relaxed = true))
        val ticker = RecordingTicker(fail = true)
        val fusion = fusion(ticker)
        setField(coordinator, "fusionController", fusion)

        assertThrows(IllegalStateException::class.java) { coordinator.stopSensors() }
        assertSame(fusion, field(coordinator, "fusionController"))
        assertNull(field(coordinator, "locationController"))
        assertEquals(1, ticker.removals)
        assertThrows(IllegalStateException::class.java) { coordinator.detach() }
        assertEquals(2, ticker.removals)
        assertDetached(coordinator)
    }

    @Test fun detachWithoutAnAttachedHostCreatesNoAndroidResources() {
        val coordinator = HomeTelemetryCoordinator()
        coordinator.detach()
        coordinator.detach()
        assertDetached(coordinator)
    }

    @Test fun unregisterOnlyTouchesTheViewModelWhenTelemetryWasRegistered() {
        val coordinator = HomeTelemetryCoordinator()
        val manager = mockk<CarTelemetryManager>(relaxed = true)
        val vm = mockk<HomeViewModel>(relaxed = true) {
            every { carManager } returns manager
        }
        var viewModelReads = 0
        val home = mockk<HomeActivity>(relaxed = true)
        every { home.viewModel } answers {
            viewModelReads++
            assertSame(home, field(coordinator, "activity"))
            vm
        }
        coordinator.attach(home)
        coordinator.unregisterTelemetry()
        assertEquals(0, viewModelReads)

        setField(coordinator, "telemetryRegistered", true)
        coordinator.detach()
        assertEquals(1, viewModelReads)
        assertFalse(field(coordinator, "telemetryRegistered") as Boolean)
        coordinator.unregisterTelemetry()
        coordinator.detach()
        assertEquals(1, viewModelReads)
    }

    @Test fun failedRegistrationDoesNotClaimOwnershipOrCreateResourcesOnDetach() {
        val coordinator = HomeTelemetryCoordinator()
        var viewModelReads = 0
        val home = mockk<HomeActivity>(relaxed = true) {
            every { viewModel } answers {
                viewModelReads++
                error("Injected registration failure")
            }
        }
        coordinator.attach(home)
        assertThrows(IllegalStateException::class.java) { coordinator.registerTelemetry() }
        assertFalse(field(coordinator, "telemetryRegistered") as Boolean)
        coordinator.detach()
        assertEquals(1, viewModelReads)
        assertDetached(coordinator)
    }

    @Test fun telemetryOutputForwardsStateAndStopsAfterDetach() {
        val coordinator = HomeTelemetryCoordinator()
        val state = MutableStateFlow(TelemetryUiState())
        val vm = mockk<HomeViewModel>(relaxed = true) {
            every { telemetryUiState } returns state
        }
        val home = mockk<HomeActivity>(relaxed = true) {
            every { viewModel } returns vm
        }
        val received = mutableListOf<TelemetryUiState>()
        coordinator.attach(home, HomeTelemetryCoordinator.Output(onTelemetryStateChanged = { received += it }))
        val scope = CoroutineScope(Dispatchers.Unconfined + Job())
        try {
            coordinator.observeTelemetry(scope)
            assertEquals(listOf(state.value), received)
            coordinator.detach()
            state.value = state.value.copy(speed = 30)
            assertEquals(1, received.size)
            assertNull(field(coordinator, "output"))
        } finally {
            coordinator.detach()
            scope.cancel()
        }
    }

    @Test fun reverseOutputForwardsOnlyTransitionsAndStopsAfterDetach() {
        val coordinator = HomeTelemetryCoordinator()
        val received = mutableListOf<Boolean>()
        coordinator.attach(mockk<HomeActivity>(relaxed = true), HomeTelemetryCoordinator.Output(onReverseChanged = { received += it }))
        val method = coordinator.javaClass.getDeclaredMethod("onMcuStateChanged", McuState::class.java)
            .apply { isAccessible = true }
        method.invoke(coordinator, McuState(reverseActive = true))
        method.invoke(coordinator, McuState(reverseActive = true, brakeActive = true))
        method.invoke(coordinator, McuState(reverseActive = false))
        assertEquals(listOf(true, false), received)
        coordinator.detach()
        method.invoke(coordinator, McuState(reverseActive = true))
        assertEquals(listOf(true, false), received)
    }

    @Test fun thermalBudgetUsesTheSuppliedFactoryOnceAndDropsItOnDetach() {
        val coordinator = HomeTelemetryCoordinator()
        val budget = budget()
        var created = 0
        coordinator.attach(mockk<HomeActivity>(relaxed = true), HomeTelemetryCoordinator.Output(createThermalBudget = {
            created++
            budget
        }))
        assertSame(budget, coordinator.thermalBudget)
        assertSame(budget, coordinator.thermalBudget)
        assertEquals(1, created)
        coordinator.detach()
        assertNull(field(coordinator, "output"))
        assertThrows(IllegalStateException::class.java) { coordinator.thermalBudget }
        assertEquals(1, created)
    }

    @Test fun initialSleepingMcuStateIsCapturedBeforeAnyEmission() {
        val powerField = com.ruben.launcherruby.utils.JancarMcuEventMonitor::class.java
            .getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val power = powerField.get(com.ruben.launcherruby.utils.JancarMcuEventMonitor)
            as MutableStateFlow<McuState>
        val previous = power.value
        try {
            power.value = previous.copy(powerAwake = false, accActive = false)
            val coordinator = HomeTelemetryCoordinator()
            assertFalse(field(coordinator, "powerAwake") as Boolean)
            val received = mutableListOf<Boolean>()
            val home = mockk<HomeActivity>(relaxed = true)
            coordinator.attach(home, HomeTelemetryCoordinator.Output(onPowerChanged = { received += it }))

            val method = coordinator.javaClass.getDeclaredMethod("onMcuStateChanged", McuState::class.java)
                .apply { isAccessible = true }
            method.invoke(coordinator, McuState(powerAwake = false, accActive = false))
            assertTrue(received.isEmpty())

            method.invoke(coordinator, McuState(powerAwake = true, accActive = true))
            assertEquals(listOf(true), received)
            coordinator.detach()
        } finally {
            power.value = previous
        }
    }

    @Test
    fun stopSensorsPreservesMapFixWhileAwakeAndExpiresWhenSleeping() {
        val powerField = com.ruben.launcherruby.utils.JancarMcuEventMonitor.javaClass.getDeclaredField("_state")
            .apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val power = powerField.get(com.ruben.launcherruby.utils.JancarMcuEventMonitor)
            as MutableStateFlow<McuState>
        val previous = power.value
        try {
            power.value = McuState(accActive = true, powerAwake = true, powerRevision = 1L)
            val coordinator = HomeTelemetryCoordinator()
            var expiredCount = 0
            val home = mockk<HomeActivity>(relaxed = true)
            val locationController = mockk<com.ruben.launcherruby.ui.home.map.HomeLocationStatusController>(relaxed = true)
            coordinator.attach(home, HomeTelemetryCoordinator.Output(onMapPositionExpired = { expiredCount++ }))
            setField(coordinator, "locationController", locationController)

            coordinator.stopSensors()
            assertEquals(0, expiredCount)
            io.mockk.verify(exactly = 1) { locationController.stopGpsForScreenStop(true) }

            power.value = McuState(accActive = false, powerAwake = false, powerRevision = 2L)
            coordinator.stopSensors()
            assertEquals(1, expiredCount)
            io.mockk.verify(exactly = 1) { locationController.stopGpsForScreenStop(false) }
            coordinator.detach()
        } finally {
            power.value = previous
        }
    }

    private fun assertDetached(coordinator: HomeTelemetryCoordinator) {
        assertNull(field(coordinator, "activity"))
        assertNull(field(coordinator, "output"))
        assertNull(coordinator.reverseActive)
        assertFalse(field(coordinator, "telemetryRegistered") as Boolean)
        resourceFields.forEach { assertNull(it, field(coordinator, it)) }
    }

    private fun fusion(ticker: FusionTickerScheduler) = HomeMapFusionController(
        isFusionEnabled = { true }, vehicleSpeedSample = { null },
        applyRealLocation = {}, applyPredictedLocation = {}, ticker = ticker,
        elapsedRealtimeMs = { 1_000L }
    ).apply {
        start()
        onGpsLocation(Location(LocationManager.GPS_PROVIDER).apply {
            latitude = 40.0
            longitude = -3.7
            accuracy = 5f
            speed = 10f
            bearing = 0f
            elapsedRealtimeNanos = 1_000_000_000L
        })
    }

    private fun budget() = HomeThermalBudgetController(
        renderStatus = { _, _, _, _ -> }, aplicarNivelesTermicos = {}, calmarDecoraciones = {},
        restaurarPreferenciaMovimiento = {}, refrescarDecoracionesMusica = {},
        isReverseActive = { false }, reduceMotionWhileDriving = { false },
        currentThermalLevel = { ThermalLevel.NORMAL }
    )

    private class RecordingTicker(private val fail: Boolean = false) : FusionTickerScheduler {
        var removals = 0
        override fun postDelayed(task: Runnable, delayMs: Long) = Unit
        override fun removeCallbacks(task: Runnable) {
            removals++
            if (fail) error("Injected ticker failure")
        }
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun setField(target: Any, name: String, value: Any?) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    private companion object {
        val resourceFields = listOf(
            "telemetryObserver", "mcuObserver", "radarObserver", "radarRuntimeController",
            "locationController", "statusIconsController", "fusionController", "budgetController", "safetyController"
        )
    }
}

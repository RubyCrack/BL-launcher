package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.HomeViewModel
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.ui.home.map.FusionTickerScheduler
import com.ruben.launcherruby.ui.home.map.HomeMapFusionController
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import sun.misc.Unsafe

class HomeTelemetryCoordinatorTest {
    @Test fun failedPowerOutputStillStopsFusionOnAccOff() {
        val coordinator = HomeTelemetryCoordinator()
        val home = allocate<HomeActivity>()
        setField(home, "mapPresentationController", allocate<com.ruben.launcherruby.ui.home.map.HomeMapPresentationController>())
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
        val home = allocate<HomeActivity>()
        setField(home, "mapPresentationController", allocate<com.ruben.launcherruby.ui.home.map.HomeMapPresentationController>())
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
        val home = allocate<HomeActivity>()
        val presentation = allocate<com.ruben.launcherruby.ui.home.map.HomeMapPresentationController>()
        val manager = io.mockk.mockk<com.ruben.launcherruby.features.maps.MapManager>(relaxed = true)
        io.mockk.every { manager.pausar() } throws IllegalStateException("SDK pause failed")
        setField(presentation, "manager", manager)
        setField(home, "mapPresentationController", presentation)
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
        val home = allocate<HomeActivity>()
        val presentation = allocate<com.ruben.launcherruby.ui.home.map.HomeMapPresentationController>()
        val manager = io.mockk.mockk<com.ruben.launcherruby.features.maps.MapManager>(relaxed = true)
        setField(presentation, "manager", manager)
        setField(home, "mapPresentationController", presentation)
        coordinator.attach(home)
        val method = coordinator.javaClass.getDeclaredMethod("onMcuStateChanged", McuState::class.java)
            .apply { isAccessible = true }
        method.invoke(coordinator, McuState(powerAwake = false))
        io.mockk.verify(exactly = 1) { manager.pausar() }
        coordinator.detach()
    }

    @Test fun accOffStopsExistingSensorsWithoutStartingMissingControllers() {
        val coordinator = HomeTelemetryCoordinator()
        val home = allocate<HomeActivity>()
        setField(home, "mapPresentationController", allocate<com.ruben.launcherruby.ui.home.map.HomeMapPresentationController>())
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

    @Test fun attachIsLazyAndRejectsReplacingTheHost() {
        val coordinator = HomeTelemetryCoordinator()
        val home = allocate<HomeActivity>()
        coordinator.attach(home)
        coordinator.attach(home)
        assertSame(home, field(coordinator, "activity"))
        resourceFields.forEach { assertNull(it, field(coordinator, it)) }
        assertThrows(IllegalStateException::class.java) { coordinator.attach(allocate()) }
        assertSame(home, field(coordinator, "activity"))
        coordinator.detach()
        assertThrows(IllegalStateException::class.java) { coordinator.attach(home) }
    }

    @Test fun detachCancelsSubscriptionsBeforeReleasingTheHost() {
        val coordinator = HomeTelemetryCoordinator()
        val home = allocate<HomeActivity>()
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
        setField(coordinator, "safetyController", allocate<HomeHmiSafetyController>())

        coordinator.detach()
        jobs.forEach { assertTrue(it.isCancelled) }
        assertEquals(1, ticker.removals)
        assertDetached(coordinator)
        coordinator.detach()
        assertEquals(1, ticker.removals)
    }

    @Test fun failedTickerCleanupStillDropsAllOwnedReferences() {
        val coordinator = HomeTelemetryCoordinator()
        val home = allocate<HomeActivity>()
        coordinator.attach(home)
        val ticker = RecordingTicker(fail = true)
        setField(coordinator, "fusionController", fusion(ticker))
        setField(coordinator, "budgetController", budget())
        setField(coordinator, "safetyController", allocate<HomeHmiSafetyController>())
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
        coordinator.attach(allocate())
        coordinator.stopSensors()
        resourceFields.forEach { assertNull(it, field(coordinator, it)) }
        coordinator.detach()
        coordinator.stopSensors()
        assertDetached(coordinator)
    }

    @Test fun stopSensorsReportsTickerFailureAndLeavesCleanupRetriable() {
        val coordinator = HomeTelemetryCoordinator()
        coordinator.attach(allocate())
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
        val home = allocate<HomeActivity>()
        val manager = allocate<CarTelemetryManager>()
        setField(manager, "receiverLock", Any())
        val viewModel = allocate<HomeViewModel>()
        setField(viewModel, "carManager", manager)
        var viewModelReads = 0
        setField(home, "viewModel\$delegate", object : Lazy<HomeViewModel> {
            override val value: HomeViewModel get() {
                viewModelReads++
                assertSame(home, field(coordinator, "activity"))
                return viewModel
            }
            override fun isInitialized() = true
        })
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
        val home = allocate<HomeActivity>()
        var viewModelReads = 0
        setField(home, "viewModel\$delegate", object : Lazy<HomeViewModel> {
            override val value: HomeViewModel get() {
                viewModelReads++
                error("Injected registration failure")
            }
            override fun isInitialized() = false
        })
        coordinator.attach(home)
        assertThrows(IllegalStateException::class.java) { coordinator.registerTelemetry() }
        assertFalse(field(coordinator, "telemetryRegistered") as Boolean)
        coordinator.detach()
        assertEquals(1, viewModelReads)
        assertDetached(coordinator)
    }

    @Test fun telemetryOutputForwardsStateAndStopsAfterDetach() {
        val coordinator = HomeTelemetryCoordinator()
        val home = allocate<HomeActivity>()
        val viewModel = allocate<HomeViewModel>()
        val state = MutableStateFlow(TelemetryUiState())
        setField(viewModel, "telemetryUiState", state)
        setField(home, "viewModel\$delegate", lazyOf(viewModel))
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
        coordinator.attach(allocate(), HomeTelemetryCoordinator.Output(onReverseChanged = { received += it }))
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
        coordinator.attach(allocate(), HomeTelemetryCoordinator.Output(createThermalBudget = {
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

    private fun assertDetached(coordinator: HomeTelemetryCoordinator) {
        assertNull(field(coordinator, "activity"))
        assertNull(field(coordinator, "output"))
        assertNull(coordinator.reverseActive)
        assertFalse(field(coordinator, "telemetryRegistered") as Boolean)
        resourceFields.forEach { assertNull(it, field(coordinator, it)) }
    }

    private fun fusion(ticker: FusionTickerScheduler) = HomeMapFusionController(
        isFusionEnabled = { false }, vehicleSpeedSample = { null },
        applyRealLocation = {}, applyPredictedLocation = {}, ticker = ticker,
        elapsedRealtimeMs = { 1L }
    )

    private fun budget() = HomeThermalBudgetController(
        renderStatus = { _, _, _ -> }, aplicarNivelesTermicos = {}, calmarDecoraciones = {},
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

    private fun setField(target: Any, name: String, value: Any) =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)

    // Attach only stores identity; bypass Android's stub constructor without faking production cleanup.
    private inline fun <reified T> allocate(): T = unsafe.allocateInstance(T::class.java) as T

    private companion object {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").let {
            it.isAccessible = true
            it.get(null) as Unsafe
        }
        val resourceFields = listOf(
            "telemetryObserver", "mcuObserver", "radarObserver", "radarRuntimeController",
            "locationController", "statusIconsController", "fusionController", "budgetController", "safetyController"
        )
    }
}

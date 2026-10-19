package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.map.FusionTickerScheduler
import com.ruben.launcherruby.ui.home.map.HomeMapFusionController
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import sun.misc.Unsafe

class HomeTelemetryCoordinatorTest {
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

    @Test fun detachCancelsSubscriptionsAndReleasesTheHostBeforeCallbacksRun() {
        val coordinator = HomeTelemetryCoordinator()
        coordinator.attach(allocate())
        coordinator.updateReverseSnapshot(true)
        val jobs = listOf(Job(), Job(), Job())
        jobs.forEach { job ->
            job.invokeOnCompletion { assertNull(field(coordinator, "activity")) }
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
        coordinator.attach(allocate())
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

    @Test fun detachWithoutAnAttachedHostCreatesNoAndroidResources() {
        val coordinator = HomeTelemetryCoordinator()
        coordinator.detach()
        coordinator.detach()
        assertDetached(coordinator)
    }

    private fun assertDetached(coordinator: HomeTelemetryCoordinator) {
        assertNull(field(coordinator, "activity"))
        assertNull(coordinator.reverseActive)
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
            "locationController", "fusionController", "budgetController", "safetyController"
        )
    }
}

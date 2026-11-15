package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducer
import com.ruben.launcherruby.ui.home.dashboard.HomeSpeedSourceCoordinator
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import sun.misc.Unsafe
import java.util.concurrent.atomic.AtomicLong

class CarTelemetryFreshnessTest {
    @Test fun constantAcceptedCanKeepsMovingWithoutVisualEmissionsWithOrWithoutStoppedGps() = runBlocking {
        for (stoppedGps in listOf(false, true)) Fixture().use { f ->
            f.acceptSpeed(50)
            val first = withTimeout(3_000L) { f.state.first { it.canSpeed == 50 } }
            DrivingActionSignals.updateVehicle(50, f.now.get())
            repeat(8) {
                f.now.addAndGet(1_000L)
                f.acceptSpeed(50)
                if (stoppedGps) DrivingActionSignals.updateGps(0, f.now.get())
                assertEquals(DrivingState.MOVING, DrivingActionSignals.currentState(f.now.get()))
            }
            assertSame("Identical magnitudes must keep the visual dirty-check", first, f.state.value)
        }
    }

    @Test fun silenceExpiresMovingAndZeroCanAtTheSpeedDeadlineAndAllowsGpsFallback() = runBlocking {
        for (speed in listOf(0, 50)) Fixture().use { f ->
            val display = HomeSpeedSourceCoordinator()
            display.onGps(23)
            f.acceptSpeed(speed)
            val fresh = withTimeout(3_000L) { f.state.first { it.canSpeed == speed } }
            assertEquals(speed, fresh.speedKmh)
            display.onTelemetry(fresh.speedKmh)
            f.now.set(11_500L)
            f.update { it }
            assertEquals(speed, f.state.value.speedKmh)
            f.now.incrementAndGet()
            val expired = withTimeout(3_000L) { f.state.first { it.speedKmh == null } }
            display.onTelemetry(expired.speedKmh)
            assertEquals(23, display.speedKmh)
            assertEquals("Trip integration retains its separate window", speed, expired.canSpeed)
        }
    }

    @Test fun rpmFramesDoNotRefreshTheVisibleSpeedClock() = runBlocking {
        Fixture().use { f ->
            f.acceptSpeed(50)
            val fresh = withTimeout(3_000L) { f.state.first { it.canSpeed == 50 } }
            assertEquals(50, fresh.speedKmh)
            f.now.set(11_000L)
            f.update { it.copy(canRpm = 2_000) }
            f.now.set(11_501L)
            withTimeout(3_000L) { f.state.first { it.speedKmh == null } }
            assertEquals(10_000L, f.field("lastCanSpeedEventMs"))
        }
    }

    private class Fixture : AutoCloseable {
        val now = AtomicLong(10_000L)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val state = MutableStateFlow(CarTelemetryManager.CarState())
        private val manager = (Unsafe::class.java.getDeclaredField("theUnsafe").apply {
            isAccessible = true
        }.get(null) as Unsafe).allocateInstance(CarTelemetryManager::class.java) as CarTelemetryManager
        private val update = CarTelemetryManager::class.java.getDeclaredMethod("updateState", Function1::class.java)
            .apply { isAccessible = true }
        private val signalFields = listOf("vehicle", "gps").map {
            DrivingActionSignals::class.java.getDeclaredField(it).apply { isAccessible = true }
        }
        private val savedSignals = signalFields.map { it.get(DrivingActionSignals) }
        init {
            signalFields.forEach { it.set(DrivingActionSignals, null) }
            for ((name, value) in mapOf(
                "stateLock" to Any(), "_state" to state, "scope" to scope, "EMIT_FRAME_MS" to 40L,
                "cachedTelemetrySource" to CarTelemetryManager.SOURCE_AUTOAI,
                "elapsedRealtime" to { now.get() }
            )) set(name, value)
        }
        fun acceptSpeed(speed: Int) = update { old ->
            set("lastCanSpeedEventMs", now.get())
            CarTelemetryStateReducer.resolvePriorities(old.copy(canSpeed = speed, canRpm = 1_500,
                canTimedOut = false, everReceivedCan = true), CarTelemetryManager.SOURCE_AUTOAI)
        }
        fun update(reduce: (CarTelemetryManager.CarState) -> CarTelemetryManager.CarState) { update.invoke(manager, reduce) }
        fun field(name: String): Any? = manager.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(manager)
        private fun set(name: String, value: Any) = manager.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.set(manager, value)
        override fun close() {
            scope.cancel()
            signalFields.zip(savedSignals).forEach { (field, value) -> field.set(DrivingActionSignals, value) }
        }
    }
}

package com.ruben.launcherruby.hardware.canbus

import android.app.Application
import android.content.Context
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState
import com.ruben.launcherruby.hardware.canbus.connection.TelemetrySourceConnectionController
import com.ruben.launcherruby.hardware.canbus.diagnostics.HvacSetpoint
import com.ruben.launcherruby.hardware.canbus.state.AverageConsumptionHistory
import com.ruben.launcherruby.hardware.canbus.state.ConsumptionSource
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionReading
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CarTelemetryPowerTest {
    @Test fun displayFiltersSlowSpeedButHistoryKeepsTheOriginalSampleDuringPendingIo() = runTest {
        Fixture(this).use { f ->
            withFuelSamples(f) { sample ->
                assertNull(sample(6f, 30.0))
                advanceTimeBy(1_000)
                assertEquals(9f, sample(9f, 60.0))
                runCurrent()
                assertEquals(8f, f.manager.averageConsumption!!.litersPer100Km, 0.001f)
                advanceTimeBy(1_000)
                assertEquals(14f, sample(14f, 60.0))
                assertEquals(12f, sample(12f, 60.0))
                runCurrent()
                assertEquals(10f, f.manager.averageConsumption!!.litersPer100Km, 0.001f)
            }
        }
    }

    @Test fun switchingTelemetrySourceCutsAverageAndRejectsPendingSamples() = runTest {
        Fixture(this).use { f ->
            withFuelSamples(f) { sample ->
                sample(6f, 60.0)
                advanceTimeBy(1_000)
                sample(6f, 60.0)
                runCurrent()
                f.manager.refreshTelemetrySource()
                assertFalse(f.manager.averageConsumption!!.historical)
                advanceTimeBy(1_000)
                sample(30f, 60.0)
                f.profile.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_ICAR)
                f.manager.refreshTelemetrySource()
                assertTrue(f.manager.averageConsumption!!.historical)
                runCurrent()
                assertEquals(6f, f.manager.averageConsumption!!.litersPer100Km, 0.001f)
                f.profile.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTO)
                f.manager.refreshTelemetrySource()
                advanceTimeBy(1_000)
                sample(8f, 60.0)
                runCurrent()
                assertTrue(f.manager.averageConsumption!!.historical)
                advanceTimeBy(1_000)
                sample(8f, 60.0)
                runCurrent()
                assertEquals(7f, f.manager.averageConsumption!!.litersPer100Km, 0.001f)
            }
        }
    }

    private fun withFuelSamples(f: Fixture, block: ((Float, Double) -> Float?) -> Unit) {
        val native = nativeStateFlow()
        val original = native.value
        mockkObject(DispatcherProvider)
        try {
            every { DispatcherProvider.io } returns StandardTestDispatcher(f.test.testScheduler)
            block { fuel, speed ->
                val now = 10_000 + f.test.testScheduler.currentTime
                native.value = NativeCanState(connected = true, fuelUnit = "L/100km",
                    instantFuelSample = fuel, lastFuelSampleAtMs = now)
                f.manager.sampleConsumptionForDisplay(now, 90.0, now, speed).reading?.litersPer100Km
            }
        } finally {
            native.value = original
            f.profile.remove(Prefs.Key.TELEMETRY_SOURCE)
            unmockkObject(DispatcherProvider)
        }
    }

    @Test fun freshHeadlightCannotResurrectExpiredDoorOrTemperature() = runTest {
        Fixture(this).use { f ->
            f.manager.registrar()
            runCurrent()
            advanceTimeBy(10_000L)
            val sample = CarServiceState(connected = true, lastSampleAtMs = 20_000L,
                headLightOn = false, lastHeadLightAtMs = 20_000L,
                doorMask = 7, lastDoorAtMs = 10_000L,
                outsideTempRaw = 0x7840, lastOutsideTempAtMs = 10_000L)
            f.manager.onCarServiceState(sample)
            advanceTimeBy(40L)
            runCurrent()
            assertEquals(0, f.manager.state.value.lucesEncendidas)
            assertEquals(CarTelemetryManager.UNKNOWN_INT, f.manager.state.value.doorMask)
            assertEquals(CarTelemetryManager.UNKNOWN_INT, f.manager.state.value.temperaturaExterior)
            assertFalse(f.manager.state.value.canTimedOut)

            advanceTimeBy(10_000L)
            f.manager.onCarServiceState(sample.copy(lastSampleAtMs = 30_040L, accOn = true))
            f.manager.onWatchdogTick(30_040L)
            advanceTimeBy(40L)
            runCurrent()
            assertTrue(f.manager.state.value.canTimedOut)
        }
    }

    @Test fun climateSetpointNeedsAConnectedSampleFromTheCurrentPowerSession() = runTest {
        Fixture(this).use { f ->
            f.manager.registrar()
            runCurrent()
            val setpoint = HvacSetpoint(celsius = 21.5f)
            val sample = NativeCanState(connected = true, driverHvacSetpoint = setpoint,
                hvacPowerRevision = f.power.value.powerRevision)

            f.manager.onNativeCanState(sample)
            advanceTimeBy(40)
            runCurrent()
            assertEquals(setpoint, f.manager.state.value.driverHvacSetpoint)

            f.manager.onNativeCanState(sample.copy(connected = false))
            advanceTimeBy(40)
            runCurrent()
            assertNull(f.manager.state.value.driverHvacSetpoint)

            f.power.value = f.power.value.copy(powerRevision = f.power.value.powerRevision + 1)
            runCurrent()
            f.manager.onNativeCanState(sample)
            advanceTimeBy(40)
            runCurrent()
            assertNull(f.manager.state.value.driverHvacSetpoint)
        }
    }

    @Test fun newRpmDoesNotExtendIcarIndicatorLifetime() = runTest {
        Fixture(this).use { f ->
            f.manager.registrar()
            runCurrent()
            val lights = CarServiceState(
                connected = true, lastSampleAtMs = 10_000L,
                lightMask = CarTelemetryManager.LIGHT_MASK_RIGHT, lastLightAtMs = 10_000L
            )
            f.manager.onCarServiceState(lights)
            advanceTimeBy(40L)
            runCurrent()
            assertEquals(CarTelemetryManager.LIGHT_MASK_RIGHT, f.manager.state.value.lightMask)
            advanceTimeBy(10_000L)
            f.manager.onCarServiceState(lights.copy(lastSampleAtMs = 20_040L, rpm = 1500, lastRpmAtMs = 20_040L))
            advanceTimeBy(40L)
            runCurrent()
            assertEquals(1500, f.manager.state.value.rpm)
            assertEquals(CarTelemetryManager.UNKNOWN_INT, f.manager.state.value.lightMask)
        }
    }

    @Test fun lightsUpdateWithoutDashboardAndExpireIndependently() = runTest {
        Fixture(this).use { f ->
            val native = nativeStateFlow()
            val original = native.value
            try {
                f.manager.registrar(); runCurrent()
                val lights = NativeCanState(connected = true, leftTurn = 1, rightTurn = 0,
                    hazard = 0, lastLightAtMs = 10_000L)
                native.value = lights
                f.manager.onNativeCanState(lights)
                advanceTimeBy(40); runCurrent()
                assertEquals(CarTelemetryManager.LIGHT_MASK_LEFT, f.manager.state.value.lightMask)
                advanceTimeBy(20_000); runCurrent()
                f.manager.onWatchdogTick(10_000L + testScheduler.currentTime)
                advanceTimeBy(40); runCurrent()
                assertEquals(CarTelemetryManager.UNKNOWN_INT, f.manager.state.value.lightMask)
            } finally { native.value = original }
        }
    }
    @Test fun normalWakePreservesPostWakeInitialReadingsAlreadyStampedAfterSleep() = runTest {
        Fixture(this).use { f ->
            f.manager.registrar(); runCurrent()
            f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 2L)
            runCurrent()
            advanceTimeBy(100)
            // Simulate wakeProbe writing a fresh post-sleep reading before onPowerChanged(true) runs.
            val postWake = NativeCanState(
                connected = true, lastDashboardAtMs = 10_100L,
                coolantTemp = 82, lastCoolantAtMs = 10_100L,
                ambientTemp = 19, lastAmbientAtMs = 10_100L
            )
            val native = nativeStateFlow()
            val saved = native.value
            try {
                native.value = postWake
                advanceTimeBy(100)
                f.power.value = f.power.value.copy(powerAwake = true, powerRevision = 2L)
                runCurrent()
                f.manager.onNativeCanState(postWake)
                advanceTimeBy(40); runCurrent()
                assertEquals(82, f.manager.state.value.coolantTemp)
                assertEquals(19, f.manager.state.value.temperaturaExterior)
            } finally {
                native.value = saved
            }
        }
    }

    @Test fun delayedNativeCallbackFromBeforeSleepCannotReenterTheNewSession() = runTest {
        Fixture(this).use { f ->
            f.manager.registrar(); runCurrent()
            val old = NativeCanState(connected = true, speed = 120,
                lastSpeedAtMs = 10_000, lastDashboardAtMs = 10_000)
            f.manager.onNativeCanState(old)
            advanceTimeBy(40); runCurrent()
            f.power.value = f.power.value.copy(powerAwake = false)
            runCurrent()
            advanceTimeBy(100)
            f.power.value = f.power.value.copy(powerAwake = true)
            runCurrent()
            f.manager.onNativeCanState(old)
            advanceTimeBy(40); runCurrent()
            assertNull(f.manager.resolvedSpeedSnapshot())
            assertNull(f.manager.state.value.speedKmh)
        }
    }

    @Test fun getterOnlyRangeExpiresAndClearsOnDisconnectWithoutPublishingMotion() = runTest {
        Fixture(this).use { f ->
            f.manager.registrar()
            val sample = NativeCanState(
                connected = true, rangeKm = 450, lastRangeAtMs = 10_000L,
                rangePowerRevision = f.power.value.powerRevision, speed = 90, rpm = 2_000
            )
            val native = nativeStateFlow()
            val saved = native.value
            try {
                native.value = sample
                f.manager.onNativeCanState(sample)
                advanceTimeBy(40); runCurrent()
                f.manager.onWatchdogTick(10_040L)
                advanceTimeBy(40); runCurrent()
                assertEquals(450, f.manager.state.value.rangeKm)
                assertTrue(f.manager.state.value.canTimedOut)
                assertNull(f.manager.resolvedSpeedSnapshot())
                assertEquals(CarTelemetryManager.UNKNOWN_INT, f.manager.state.value.canRpm)

                advanceTimeBy(10_000L); runCurrent()
                val now = 10_000L + testScheduler.currentTime
                f.manager.onWatchdogTick(now)
                advanceTimeBy(40); runCurrent()
                assertEquals(CarTelemetryManager.UNKNOWN_INT, f.manager.state.value.rangeKm)

                f.manager.onNativeCanState(sample.copy(lastRangeAtMs = now))
                advanceTimeBy(40); runCurrent()
                assertEquals(450, f.manager.state.value.rangeKm)
                f.manager.onNativeCanState(sample.copy(connected = false))
                advanceTimeBy(40); runCurrent()
                assertEquals(CarTelemetryManager.UNKNOWN_INT, f.manager.state.value.rangeKm)
            } finally {
                native.value = saved
            }
        }
    }

    @Test fun returningHomeKeepsTheGetterRangeAlreadyReadInTheCurrentPowerSession() = runTest {
        Fixture(this).use { f ->
            val native = nativeStateFlow()
            val saved = native.value
            try {
                f.manager.registrar()
                f.manager.desregistrar()
                f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 1L)
                f.power.value = f.power.value.copy(powerAwake = true)
                advanceTimeBy(100)
                val wakeSample = NativeCanState(connected = true, rangeKm = 450,
                    lastRangeAtMs = 10_100L, rangePowerRevision = 1L)
                native.value = wakeSample
                advanceTimeBy(500)
                f.replaceScope()
                f.manager.registrar()

                assertEquals(450, f.manager.state.value.rangeKm)
                assertNull(f.manager.resolvedSpeedSnapshot())

                native.value = wakeSample.copy(rangePowerRevision = 0L)
                f.manager.onWatchdogTick(10_600L)
                advanceTimeBy(40); runCurrent()
                assertEquals(CarTelemetryManager.UNKNOWN_INT, f.manager.state.value.rangeKm)
            } finally {
                native.value = saved
            }
        }
    }

    @Test fun jitterBurstsPublishAtMostOncePer40MillisecondFrame() = runTest {
        Fixture(this).use { f ->
            val emissions = mutableListOf<Long>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                f.manager.state.collect { emissions += testScheduler.currentTime }
            }
            repeat(1_000) { index ->
                f.acceptSpeed(120 + index % 2)
                advanceTimeBy(1)
            }
            runCurrent()
            assertTrue(emissions.size <= 26)
            assertTrue(emissions.zipWithNext().all { (before, after) -> after - before >= 40 })
        }
    }

    @Test fun failedWakeRegistrationDoesNotKillTheNextPowerCycle() = runTest {
        Fixture(this).use { f ->
            var starts = 0
            every { f.connections.start() } answers {
                if (++starts == 2) error("Injected receiver failure")
                true
            }
            f.manager.registrar(); runCurrent()
            repeat(2) {
                f.power.value = f.power.value.copy(powerAwake = false)
                runCurrent()
                f.power.value = f.power.value.copy(powerAwake = true)
                runCurrent()
            }
            assertEquals(3, starts)
            f.acceptSpeed(30)
            advanceTimeBy(40); runCurrent()
            assertEquals(30, f.manager.state.value.speedKmh)
        }
    }

    @Test fun wallClockJumpOfTwoHoursCannotExpireSpeedOrLiveAverage() = runTest {
        Fixture(this).use { f ->
            val history = f.field("averageHistory") as AverageConsumptionHistory
            val sample = InstantConsumptionReading(6f, ConsumptionSource.RAISE_PSA)
            val wall = System.currentTimeMillis()
            history.update(9_000, wall, sample, 60.0)
            history.update(10_000, wall + 7_200_000, sample, 60.0)
            f.acceptSpeed(120)
            assertEquals(wall + 7_200_000, f.manager.averageConsumption!!.recordedAtMs)
            assertFalse(f.manager.averageConsumption!!.historical)
            advanceTimeBy(1_500); runCurrent()
            assertEquals(120, f.manager.resolvedSpeedSnapshot()?.speedKmh)
            advanceTimeBy(1); runCurrent()
            assertNull(f.manager.resolvedSpeedSnapshot())
            advanceTimeBy(3_500); runCurrent()
            assertTrue(f.manager.averageConsumption!!.historical)
        }
    }

    @Test fun shortStrWhileUnregisteredCannotReplayThePreviousDriveSample() = runTest {
        Fixture(this).use { f ->
            f.manager.registrar(); runCurrent()
            f.acceptSpeed(120)
            advanceTimeBy(40); runCurrent()
            f.manager.desregistrar()
            f.power.value = f.power.value.copy(powerAwake = false, powerRevision = 1)
            f.power.value = f.power.value.copy(powerAwake = true, powerRevision = 2)
            advanceTimeBy(100)
            f.replaceScope()
            f.manager.registrar()
            assertNull(f.manager.resolvedSpeedSnapshot())
            assertNull(f.manager.state.value.speedKmh)
        }
    }

    @Test fun accOffStopsWorkRejectsLateSamplesAndWakeDoesNotReplaySpeed() = runTest {
        Fixture(this).use { f ->
            f.manager.registrar()
            runCurrent()
            f.acceptSpeed(120)
            advanceTimeBy(40); runCurrent()
            assertEquals(120, f.manager.state.value.speedKmh)

            f.power.value = f.power.value.copy(powerAwake = false)
            runCurrent()
            verify(exactly = 1) { f.connections.stop() }
            assertNull(f.manager.state.value.speedKmh)
            f.acceptSpeed(125)
            advanceTimeBy(60_000); runCurrent()
            assertNull(f.manager.resolvedSpeedSnapshot())
            assertNull(f.manager.state.value.speedKmh)

            f.power.value = f.power.value.copy(powerAwake = true)
            runCurrent()
            verify(exactly = 2) { f.connections.start() }
            assertNull(f.manager.resolvedSpeedSnapshot())
            f.acceptSpeed(30)
            advanceTimeBy(40); runCurrent()
            assertEquals(30, f.manager.state.value.speedKmh)
        }
    }

    @Test fun reRegistrationInvalidatesRetainedDisplayBeforeAnyDelayedEmission() = runTest {
        Fixture(this).use { f ->
            f.manager.registrar()
            runCurrent()
            f.acceptSpeed(120)
            advanceTimeBy(40); runCurrent()
            f.manager.desregistrar()
            advanceTimeBy(2_000)
            f.replaceScope()
            f.manager.registrar()
            assertNull(f.manager.state.value.speedKmh)
        }
    }

    @Test fun speedExpiresAt1501MonotonicMillisecondsAndPublishesWithinOneFrame() = runTest {
        Fixture(this).use { f ->
            f.acceptSpeed(120)
            advanceTimeBy(1_500); runCurrent()
            assertEquals(120, f.manager.resolvedSpeedSnapshot()?.speedKmh)
            advanceTimeBy(1); runCurrent()
            assertNull(f.manager.resolvedSpeedSnapshot())
            advanceTimeBy(40); runCurrent()
            assertNull(f.manager.state.value.speedKmh)
        }
    }

    @Test fun emptyBroadcastAndDisconnectedFallbackDoNotClearTimeoutOrInjectCoolant() = runTest {
        Fixture(this).use { f ->
            val native = nativeStateFlow()
            val originalNative = native.value
            try {
                f.manager.registrar(); runCurrent()
                f.manager.onCarIntent(android.content.Intent("com.jancar.canbus.common"))
                advanceTimeBy(40); runCurrent()
                assertTrue(f.manager.state.value.canTimedOut)

                native.value = NativeCanState(connected = false, coolantTemp = 92, lastCoolantAtMs = 10_000L)
                f.manager.onWatchdogTick(10_500L)
                advanceTimeBy(40); runCurrent()
                assertEquals(CarTelemetryManager.UNKNOWN_INT, f.manager.state.value.coolantTemp)
            } finally {
                native.value = originalNative
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun nativeStateFlow(): MutableStateFlow<NativeCanState> =
        JancarCanBusClient.javaClass.getDeclaredField("_state")
            .apply { isAccessible = true }.get(null) as MutableStateFlow<NativeCanState>

    private class Fixture(val test: TestScope) : AutoCloseable {
        private val context = RuntimeEnvironment.getApplication()
        private val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val profile = ProfilePrefsManager(context)
        val manager: CarTelemetryManager
        val connections = mockk<TelemetrySourceConnectionController>(relaxed = true)
        @Suppress("UNCHECKED_CAST")
        val power = JancarMcuEventMonitor::class.java.getDeclaredField("_state").run {
            isAccessible = true
            get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        }
        private val originalPower = power.value
        init {
            power.value = McuState()
            prefs.edit().clear().commit()
            manager = CarTelemetryManager(context, profile) { 10_000 + test.testScheduler.currentTime }
            every { connections.start() } returns true
            set("connectionController", connections)
            replaceScope()
        }
        fun replaceScope() {
            (field("scope") as CoroutineScope).cancel()
            val parent = test.backgroundScope.coroutineContext
            set("scope", CoroutineScope(parent + SupervisorJob(parent[Job]) + StandardTestDispatcher(test.testScheduler)))
        }
        fun acceptSpeed(speed: Int) {
            val now = 10_000 + test.testScheduler.currentTime
            manager.onNativeCanState(NativeCanState(connected = true, speed = speed,
                lastSpeedAtMs = now, lastDashboardAtMs = now))
            test.runCurrent()
        }
        fun field(name: String): Any? = manager.javaClass.getDeclaredField(name).run { isAccessible = true; get(manager) }
        private fun set(name: String, value: Any) = manager.javaClass.getDeclaredField(name).run { isAccessible = true; set(manager, value) }
        override fun close() {
            manager.desregistrar()
            (field("scope") as CoroutineScope).cancel()
            power.value = originalPower
            prefs.edit().clear().commit()
        }
    }
}

package com.ruben.launcherruby.hardware.canbus

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class CarTelemetryManagerSampleFreshnessTest {
    @Test fun nativeAmbientExpiresAfterReconnectEvenWithFreshDriveData() {
        val context = isolatedContext()
        val prefs = ProfilePrefsManager(context)
        prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTOAI)
        var now = SystemClock.elapsedRealtime()
        val manager = CarTelemetryManager(context, prefs) { now }
        val native = nativeStateFlow()
        val original = native.value
        val read = JancarCanBusClient.javaClass.getDeclaredMethod("readDashboard", android.os.Parcel::class.java,
            Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        fun callback(ambient: Float) {
            val parcel = android.os.Parcel.obtain()
            try {
                listOf(1, 100, 750, 1500, 50, 0, 0).forEach(parcel::writeInt)
                listOf(0f, 0f, 0f, 1f, 85f, 0f, 0f, ambient).forEach(parcel::writeFloat)
                repeat(3) { parcel.writeInt(0) }
                parcel.setDataPosition(0)
                read.invoke(JancarCanBusClient, parcel, true)
            } finally { parcel.recycle() }
        }
        try {
            callback(20f)
            val valid = native.value
            now = valid.lastDashboardAtMs
            manager.onNativeCanState(valid)
            await { manager.state.value.temperaturaExterior == valid.ambientTemp }
            SystemClock.sleep(20)
            callback(Float.NaN)
            assertEquals(valid.lastAmbientAtMs, native.value.lastAmbientAtMs)
            manager.onNativeCanState(native.value.copy(connected = false))
            now += 20_000L
            manager.onNativeCanState(native.value.copy(connected = true, speed = 35,
                lastDashboardAtMs = now, lastSpeedAtMs = now, lastRpmAtMs = now))
            await { manager.state.value.temperaturaExterior == CarTelemetryManager.UNKNOWN_INT }
            assertEquals(35, manager.resolvedSpeedSnapshot()!!.speedKmh)
        } finally {
            manager.desregistrar()
            native.value = original
            context.filesDir.deleteRecursively()
        }
    }

    @Test fun olderIcarDriveValuesCannotReplaceNewerNativeValueAndClock() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val context = object : ContextWrapper(target.applicationContext) {
            private val prefix = "telemetry-freshness-${UUID.randomUUID()}"
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(super.getFilesDir(), prefix).apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("$prefix-$name", mode)
        }
        val prefs = ProfilePrefsManager(context)
        prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTO)
        val manager = CarTelemetryManager(context, prefs)
        try {
            val now = SystemClock.elapsedRealtime()
            manager.onNativeCanState(NativeCanState(
                connected = true, speed = 50, rpm = 1_500,
                lastDashboardAtMs = now, lastSpeedAtMs = now, lastRpmAtMs = now
            ))
            manager.onCarServiceState(CarServiceState(
                connected = true, speed = 20, rpm = 500, doorMask = 0,
                lastSampleAtMs = now, lastSpeedAtMs = now - 1_000L, lastRpmAtMs = now - 1_000L
            ))
            val retained = requireNotNull(manager.resolvedSpeedSnapshot())
            assertEquals(50, retained.speedKmh)
            assertEquals(now, retained.sampledAtMs)
            await { manager.state.value.rpm == 1_500 }

            val newer = SystemClock.elapsedRealtime()
            manager.onCarServiceState(CarServiceState(
                connected = true, speed = 0, rpm = 0, doorMask = 0,
                lastSampleAtMs = newer, lastSpeedAtMs = newer, lastRpmAtMs = newer
            ))
            val stopped = requireNotNull(manager.resolvedSpeedSnapshot())
            assertEquals(0, stopped.speedKmh)
            assertEquals(newer, stopped.sampledAtMs)
            await { manager.state.value.rpm == 0 }
        } finally {
            manager.desregistrar()
            context.filesDir.deleteRecursively()
        }
    }

    @Test fun disabledTorqueSharedClocksDoNotReturnAfterAutoAiAndIcarRoundTrips() {
        val context = isolatedContext()
        val prefs = ProfilePrefsManager(context)
        prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTO)
        val manager = CarTelemetryManager(context, prefs)
        val native = nativeStateFlow()
        val icar = carServiceStateFlow()
        val originalNative = native.value
        val originalIcar = icar.value
        try {
            manager.onTorqueIntent(torqueIntent(coolant = 88f, voltage = 14.8f))
            val firstObdAt = SystemClock.elapsedRealtime()
            await {
                manager.state.value.coolantTemp == 88 &&
                    manager.state.value.batteryVoltage == 14.8f
            }

            val autoAiAt = SystemClock.elapsedRealtime()
            val nativeFallback = NativeCanState(
                connected = true,
                coolantTemp = 70,
                lastDashboardAtMs = autoAiAt,
                lastCoolantAtMs = autoAiAt
            )
            native.value = nativeFallback
            prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTOAI)
            manager.refreshTelemetrySource()
            manager.onNativeCanState(nativeFallback)
            assertTrue(SystemClock.elapsedRealtime() - firstObdAt < 10_000L)
            await { manager.state.value.coolantTemp == 70 }

            val autoAiReturnAt = SystemClock.elapsedRealtime()
            val newerNativeFallback = nativeFallback.copy(
                coolantTemp = 71,
                lastDashboardAtMs = autoAiReturnAt,
                lastCoolantAtMs = autoAiReturnAt
            )
            native.value = newerNativeFallback
            prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTO)
            manager.refreshTelemetrySource()
            manager.onNativeCanState(newerNativeFallback)
            await { manager.state.value.coolantTemp == 71 }
            assertTrue(SystemClock.elapsedRealtime() - firstObdAt < 10_000L)

            manager.onTorqueIntent(torqueIntent(coolant = 89f, voltage = 14.8f))
            val voltageObdAt = SystemClock.elapsedRealtime()
            await {
                manager.state.value.coolantTemp == 89 &&
                    manager.state.value.batteryVoltage == 14.8f
            }

            val icarAt = SystemClock.elapsedRealtime()
            val icarFallback = CarServiceState(
                connected = true,
                batteryVoltage = 13.9f,
                lastSampleAtMs = icarAt,
                lastBatteryAtMs = icarAt
            )
            icar.value = icarFallback
            prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_ICAR)
            manager.refreshTelemetrySource()
            manager.onCarServiceState(icarFallback)
            assertTrue(SystemClock.elapsedRealtime() - voltageObdAt < 10_000L)
            await { manager.state.value.batteryVoltage == 13.9f }

            val icarReturnAt = SystemClock.elapsedRealtime()
            val newerIcarFallback = icarFallback.copy(
                batteryVoltage = 13.7f,
                lastSampleAtMs = icarReturnAt,
                lastBatteryAtMs = icarReturnAt
            )
            icar.value = newerIcarFallback
            prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTO)
            manager.refreshTelemetrySource()
            manager.onCarServiceState(newerIcarFallback)
            await { manager.state.value.batteryVoltage == 13.7f }
            assertTrue(SystemClock.elapsedRealtime() - voltageObdAt < 10_000L)

            manager.onTorqueIntent(torqueIntent(coolant = 90f, voltage = 14.4f))
            await {
                manager.state.value.coolantTemp == 90 &&
                    manager.state.value.batteryVoltage == 14.4f
            }
        } finally {
            native.value = originalNative
            icar.value = originalIcar
            manager.desregistrar()
            context.filesDir.deleteRecursively()
        }
    }

    @Test fun sourceRefreshRejectsTorqueCallbackAlreadyWaitingForStateLock() {
        val context = isolatedContext()
        val prefs = ProfilePrefsManager(context)
        prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTO)
        val manager = CarTelemetryManager(context, prefs)
        val native = nativeStateFlow()
        val icar = carServiceStateFlow()
        val originalNative = native.value
        val originalIcar = icar.value
        var worker: Thread? = null
        try {
            manager.onTorqueIntent(torqueIntent(coolant = 80f, voltage = 14f))
            await {
                manager.state.value.coolantTemp == 80 &&
                    manager.state.value.batteryVoltage == 14f
            }

            val workerFailure = AtomicReference<Throwable?>(null)
            synchronized(stateLock(manager)) {
                val torqueWorker = Thread({
                    try {
                        manager.onTorqueIntent(torqueIntent(coolant = 99f, voltage = 15.1f))
                    } catch (failure: Throwable) {
                        workerFailure.set(failure)
                    }
                }, "torque-source-race")
                worker = torqueWorker
                torqueWorker.start()
                awaitUpdateStateLock(torqueWorker)

                val fallbackAt = SystemClock.elapsedRealtime()
                native.value = NativeCanState(
                    connected = true,
                    coolantTemp = 70,
                    lastDashboardAtMs = fallbackAt,
                    lastCoolantAtMs = fallbackAt
                )
                icar.value = CarServiceState(
                    connected = true,
                    batteryVoltage = 13.8f,
                    lastSampleAtMs = fallbackAt,
                    lastBatteryAtMs = fallbackAt
                )
                prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTOAI)
                manager.refreshTelemetrySource()
            }

            val completedWorker = requireNotNull(worker)
            completedWorker.join(3_000L)
            assertFalse("Torque callback remained alive after releasing stateLock", completedWorker.isAlive)
            workerFailure.get()?.let { throw AssertionError("Torque callback failed", it) }
            await {
                manager.state.value.coolantTemp == 70 &&
                    manager.state.value.batteryVoltage.isNaN()
            }

            prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTO)
            manager.refreshTelemetrySource()
            await {
                manager.state.value.coolantTemp == 70 &&
                    manager.state.value.batteryVoltage == 13.8f
            }
        } finally {
            worker?.join(1_000L)
            native.value = originalNative
            icar.value = originalIcar
            manager.desregistrar()
            context.filesDir.deleteRecursively()
        }
    }

    private fun isolatedContext(): Context {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        return object : ContextWrapper(target.applicationContext) {
            private val prefix = "telemetry-freshness-${UUID.randomUUID()}"
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(super.getFilesDir(), prefix).apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) =
                super.getSharedPreferences("$prefix-$name", mode)
        }
    }

    private fun torqueIntent(coolant: Float, voltage: Float): Intent = Intent().apply {
        putExtra("keys", arrayOf("ff1005", "ff1042"))
        putExtra("values", floatArrayOf(coolant, voltage))
    }

    @Suppress("UNCHECKED_CAST")
    private fun nativeStateFlow(): MutableStateFlow<NativeCanState> =
        JancarCanBusClient::class.java.getDeclaredField("_state").let { field ->
            field.isAccessible = true
            field.get(JancarCanBusClient) as MutableStateFlow<NativeCanState>
        }

    @Suppress("UNCHECKED_CAST")
    private fun carServiceStateFlow(): MutableStateFlow<CarServiceState> =
        JancarCarServiceClient::class.java.getDeclaredField("_state").let { field ->
            field.isAccessible = true
            field.get(JancarCarServiceClient) as MutableStateFlow<CarServiceState>
        }

    private fun stateLock(manager: CarTelemetryManager): Any =
        CarTelemetryManager::class.java.getDeclaredField("stateLock").let { field ->
            field.isAccessible = true
            requireNotNull(field.get(manager))
        }

    private fun awaitUpdateStateLock(thread: Thread) {
        val deadline = SystemClock.elapsedRealtime() + 3_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val blockedInUpdateState = thread.state == Thread.State.BLOCKED &&
                thread.stackTrace.any {
                    it.className == CarTelemetryManager::class.java.name &&
                        it.methodName in setOf("updateState", "getTelemetrySource")
                }
            if (blockedInUpdateState) return
            Thread.yield()
        }
        assertTrue(
            "Torque worker did not block in updateState: state=${thread.state} stack=${thread.stackTrace.contentToString()}",
            false
        )
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 3_000L
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20L)
        assertNotNull(if (condition()) Any() else null)
    }
}

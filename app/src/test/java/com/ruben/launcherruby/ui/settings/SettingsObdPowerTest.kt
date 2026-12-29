package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.databinding.TabConnectionsObdBinding
import com.ruben.launcherruby.hardware.obd.C4FapResult
import com.ruben.launcherruby.hardware.obd.C4FapReading
import com.ruben.launcherruby.hardware.obd.ObdConnectionKind
import com.ruben.launcherruby.hardware.obd.ObdDashboardTelemetry
import com.ruben.launcherruby.hardware.obd.ObdDevice
import com.ruben.launcherruby.hardware.obd.ObdProbe
import com.ruben.launcherruby.hardware.obd.ObdTrace
import com.ruben.launcherruby.hardware.obd.ObdTransport
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsObdPowerTest {
    @Test fun accOffCancelsAnActiveProbeAndRejectsNewOperationsUntilWake() = runTest {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).create().get()
        val controller = SettingsObdController(activity, mockk(relaxed = true), {}, {})
        val view = TabConnectionsObdBinding.inflate(LayoutInflater.from(RuntimeEnvironment.getApplication()))
        fun set(name: String, value: Any) = controller.javaClass.getDeclaredField(name).run {
            isAccessible = true; set(controller, value)
        }
        @Suppress("UNCHECKED_CAST")
        val power = JancarMcuEventMonitor::class.java.getDeclaredField("_state").run {
            isAccessible = true; get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        }
        val original = power.value
        val start = controller.javaClass.getDeclaredMethod("startOperation", TabConnectionsObdBinding::class.java,
            Boolean::class.javaPrimitiveType, Function2::class.java).apply { isAccessible = true }
        set("binding", view)
        set("scope", backgroundScope)
        var closed = false
        var started = 0
        val probe: suspend (Long) -> Unit = {
            val transport = object : ObdTransport {
                override suspend fun connect() { started++ }
                override suspend fun write(bytes: ByteArray) = Unit
                override suspend fun read(): ByteArray = awaitCancellation()
                override fun close() { closed = true }
            }
            ObdProbe.run(transport, ObdTrace(), {}, {})
        }
        try {
            assertEquals(View.GONE, view.obdProgress.visibility)
            power.value = McuState()
            start.invoke(controller, view, true, probe)
            runCurrent()
            assertEquals(1, started)
            assertEquals(View.VISIBLE, view.obdProgress.visibility)
            view.obdStatus.text = "Connecting"
            power.value = McuState(powerAwake = false)
            runCurrent()
            assertEquals(View.GONE, view.obdProgress.visibility)
            assertTrue("ACC_OFF must close the active transport through probe finally", closed)
            assertEquals(RuntimeEnvironment.getApplication().getString(R.string.settings_obd_disconnected), view.obdStatus.text.toString())
            start.invoke(controller, view, true, probe)
            runCurrent()
            assertEquals(1, started)
            power.value = McuState(powerAwake = true)
            runCurrent()
            assertEquals("Wake must not reconnect automatically", 1, started)
            start.invoke(controller, view, true, probe)
            runCurrent()
            assertEquals(2, started)

            val release = CompletableDeferred<Unit>()
            val closing: suspend (Long) -> Unit = {
                try { awaitCancellation() } finally { withContext(NonCancellable) { release.await() } }
            }
            val queued: suspend (Long) -> Unit = { started++ }
            start.invoke(controller, view, true, closing)
            runCurrent()
            start.invoke(controller, view, true, queued)
            runCurrent()
            start.invoke(controller, view, true, queued)
            runCurrent()
            assertEquals("The third request must wait for the first cleanup", 2, started)
            power.value = McuState(powerAwake = false, powerRevision = 1L)
            power.value = McuState(powerAwake = true, powerRevision = 2L)
            release.complete(Unit)
            runCurrent()
            assertEquals("An operation queued before STR must not start after wake", 2, started)
            assertFalse(view.btnObdDisconnect.isEnabled)

            val closeStarted = CompletableDeferred<Unit>()
            val closeFinished = CompletableDeferred<Unit>()
            val failedProbe: suspend (Long) -> Unit = {
                val transport = object : ObdTransport {
                    override suspend fun connect() = Unit
                    override suspend fun write(bytes: ByteArray) = Unit
                    override suspend fun read(): ByteArray = throw IOException("Device disconnected")
                    override fun close() { closeStarted.complete(Unit) }
                    override suspend fun awaitClosed() = closeFinished.await()
                }
                ObdProbe.run(transport, ObdTrace())
            }
            start.invoke(controller, view, true, failedProbe)
            try {
                runCurrent()
                assertTrue("The failed probe must already be closing", closeStarted.isCompleted)
                power.value = McuState(powerAwake = false, powerRevision = 3L)
                runCurrent()
                assertEquals(View.GONE, view.obdProgress.visibility)
            } finally {
                closeFinished.complete(Unit)
            }
            runCurrent()
            assertEquals(activity.getString(R.string.settings_obd_disconnected), view.obdStatus.text.toString())
            assertFalse(view.btnObdDisconnect.isEnabled)
        } finally {
            (controller.javaClass.getDeclaredField("operation").run { isAccessible = true; get(controller) } as? Job)?.cancel()
            power.value = original
        }
    }

    @Test fun sessionFapPublishesDeduplicatesAndInvalidatesOnSleepOrPowerCycle() = runTest {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val fap = ObdDashboardTelemetry.live(app).fap
        prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, true).apply()
        ObdDashboardTelemetry.remember(prefs, ObdConnectionKind.BLE, TEST_ADDRESS)
        @Suppress("UNCHECKED_CAST")
        val power = JancarMcuEventMonitor::class.java.getDeclaredField("_state").run {
            isAccessible = true; get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        }
        val original = power.value
        val reading = C4FapReading(true, 226, 224, 4.045, 5, 12, 12_000)
        val emitted = mutableListOf<C4FapReading?>()
        val collector = launch { fap.readings.collect { emitted += it } }
        try {
            fap.clear()
            power.value = McuState(powerAwake = true, powerRevision = 10L)
            runCurrent()
            assertNull(fap.current()?.lastReading)

            assertTrue(fap.publish("BLE|$TEST_ADDRESS", 10L, C4FapResult.Success(reading)))
            runCurrent()
            assertTrue(fap.current()?.lastReading!!.readAtMillis > 0)
            assertEquals(reading, fap.current()?.lastReading?.copy(readAtMillis = 0L))
            assertEquals(reading, emitted.last()?.copy(readAtMillis = 0L))
            val countAfterPublish = emitted.size

            // Unrelated MCU field change must not re-emit identical reading
            power.value = power.value.copy(brakeActive = true)
            runCurrent()
            assertEquals(countAfterPublish, emitted.size)

            // Sleep invalidates reading; waking with same revision restores it
            power.value = power.value.copy(powerAwake = false)
            runCurrent()
            assertNull(fap.current()?.lastReading)
            assertNull(emitted.last())

            power.value = power.value.copy(powerAwake = true)
            runCurrent()
            assertEquals(reading, fap.current()?.lastReading?.copy(readAtMillis = 0L))
            assertEquals(reading, emitted.last()?.copy(readAtMillis = 0L))

            // New powerRevision permanently invalidates old reading
            power.value = power.value.copy(powerRevision = 11L)
            runCurrent()
            assertNull(fap.current()?.lastReading)
            assertNull(emitted.last())

            assertTrue(fap.publish("BLE|$TEST_ADDRESS", 11L, C4FapResult.Success(reading)))
            runCurrent()
            assertEquals(reading, fap.current()?.lastReading?.copy(readAtMillis = 0L))
            fap.clear()
            runCurrent()
            assertNull(fap.current()?.lastReading)
            assertNull(emitted.last())
        } finally {
            collector.cancelAndJoin()
            ObdDashboardTelemetry.forget(prefs)
            prefs.edit().remove(Prefs.Key.OBD_ENABLED).apply()
            power.value = original
        }
    }

    @Test fun rememberedAdapterChangesOwnFapInvalidation() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val fap = ObdDashboardTelemetry.live(app).fap
        prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, true).apply()
        @Suppress("UNCHECKED_CAST")
        val power = JancarMcuEventMonitor::class.java.getDeclaredField("_state").run {
            isAccessible = true; get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        }
        val original = power.value
        val reading = C4FapReading(false, 120, 400, 1.25, 3, 20, 80_000)
        try {
            power.value = McuState(powerAwake = true, powerRevision = 5L)
            ObdDashboardTelemetry.remember(prefs, ObdConnectionKind.BLE, "00:11:22:33:44:55")
            assertTrue(fap.publish("BLE|$TEST_ADDRESS", 5L, C4FapResult.Success(reading)))
            ObdDashboardTelemetry.remember(prefs, ObdConnectionKind.BLE, "00:11:22:33:44:55")
            assertNotNull(fap.current()?.lastReading)
            ObdDashboardTelemetry.remember(prefs, ObdConnectionKind.BLE, "00:11:22:33:44:66")
            assertNull(fap.current()?.lastReading)
            assertFalse(fap.publish("BLE|$TEST_ADDRESS", 5L, C4FapResult.Success(reading)))
            assertTrue(fap.publish("BLE|00:11:22:33:44:66", 5L, C4FapResult.Success(reading)))
            ObdDashboardTelemetry.forget(prefs)
            assertNull(fap.current()?.lastReading)
        } finally {
            ObdDashboardTelemetry.forget(prefs)
            prefs.edit().remove(Prefs.Key.OBD_ENABLED).apply()
            power.value = original
        }
    }

    @Test fun connectPreservesC4FapWhenRejectedOrDisabledAndControllerHandlesForgetPolicy() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).create().get()
        val prefs = activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val fap = ObdDashboardTelemetry.live(activity).fap
        val controller = SettingsObdController(activity, mockk(relaxed = true), {}, {})
        val view = TabConnectionsObdBinding.inflate(LayoutInflater.from(RuntimeEnvironment.getApplication()))
        @Suppress("UNCHECKED_CAST")
        val power = JancarMcuEventMonitor::class.java.getDeclaredField("_state").run {
            isAccessible = true; get(JancarMcuEventMonitor) as MutableStateFlow<McuState>
        }
        val original = power.value
        val reading = C4FapReading(false, 120, 400, 1.25, 3, 20, 80_000)
        val device = ObdDevice("00:11:22:33:44:55", "OBD", -50, false)
        val connectMethod = controller.javaClass.getDeclaredMethod(
            "connect", ObdDevice::class.java, ObdConnectionKind::class.java
        ).apply { isAccessible = true }
        val chooseKindMethod = controller.javaClass.getDeclaredMethod(
            "chooseKind", ObdConnectionKind::class.java
        ).apply { isAccessible = true }

        try {
            prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, true).apply()
            controller.bind(view)
            runCurrent()

            // 1. Rejected startOperation (!powerAwake) must preserve existing C4Fap reading
            ObdDashboardTelemetry.remember(prefs, ObdConnectionKind.BLE, TEST_ADDRESS)
            power.value = McuState(powerAwake = true, powerRevision = 5L)
            assertTrue(fap.publish("BLE|$TEST_ADDRESS", 5L, C4FapResult.Success(reading)))
            power.value = power.value.copy(powerAwake = false)
            connectMethod.invoke(controller, device, ObdConnectionKind.BLE)
            runCurrent()
            power.value = McuState(powerAwake = true, powerRevision = 5L)
            assertEquals(reading, fap.current()?.lastReading?.copy(readAtMillis = 0L))

            // 2. Admitted connect with queryC4Fap == false must preserve existing C4Fap reading
            connectMethod.invoke(controller, device, ObdConnectionKind.BLE)
            runCurrent()
            assertEquals(reading, fap.current()?.lastReading?.copy(readAtMillis = 0L))
            view.btnObdDisconnect.performClick()
            advanceTimeBy(2_001)
            runCurrent()

            // 4. Switching Classic <-> BLE preserves C4Fap reading and remembered adapter
            ObdDashboardTelemetry.remember(prefs, ObdConnectionKind.BLE, device.address)
            assertTrue(fap.publish("BLE|$TEST_ADDRESS", 5L, C4FapResult.Success(reading)))
            chooseKindMethod.invoke(controller, ObdConnectionKind.CLASSIC)
            advanceTimeBy(2_001)
            runCurrent()
            assertEquals(reading, fap.current()?.lastReading?.copy(readAtMillis = 0L))
            assertNotNull(prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null))

            // 5. Explicit disconnect forgets adapter and clears the sample
            assertTrue(view.btnObdDisconnect.isEnabled)
            view.btnObdDisconnect.performClick()
            assertNull(prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null))
            assertNull(fap.current()?.lastReading)

            // 6. Disabling OBD_ENABLED forgets adapter and clears C4Fap reading
            ObdDashboardTelemetry.remember(prefs, ObdConnectionKind.CLASSIC, device.address)
            view.switchObdEnabled.isChecked = false
            assertNull(prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null))
            assertNull(fap.current()?.lastReading)
        } finally {
            controller.pause()
            ObdProbe.awaitSessionIdle()
            advanceTimeBy(2_001)
            runCurrent()
            ObdDashboardTelemetry.forget(prefs)
            prefs.edit().remove(Prefs.Key.OBD_ENABLED).apply()
            power.value = original
            Dispatchers.resetMain()
        }
    }

    @Test fun drivingBlocksSearchFapBluetoothSettingsAndExport() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).create().get()
        val prefs = activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(Prefs.Key.OBD_ENABLED, true).commit()
        ObdDashboardTelemetry.remember(prefs, ObdConnectionKind.BLE, TEST_ADDRESS)
        var exports = 0
        var permissionRequests = 0
        val controller = SettingsObdController(
            activity, mockk(relaxed = true),
            requestPermissions = { permissionRequests++ },
            export = { exports++ }
        )
        val view = TabConnectionsObdBinding.inflate(LayoutInflater.from(RuntimeEnvironment.getApplication()))
        val signals = com.ruben.launcherruby.core.safety.DrivingActionSignals
        val vehicleField = signals::class.java.getDeclaredField("vehicle").apply { isAccessible = true }
        val originalVehicle = vehicleField.get(signals)
        try {
            controller.bind(view)
            signals.updateVehicle(40, android.os.SystemClock.elapsedRealtime())
            view.btnObdSearch.performClick()
            view.btnObdC4Fap.performClick()
            view.btnObdBluetoothSettings.performClick()
            view.btnObdExport.performClick()
            runCurrent()
            assertEquals(0, permissionRequests)
            assertEquals(0, exports)
            assertNull(org.robolectric.Shadows.shadowOf(activity).nextStartedActivity)
        } finally {
            controller.pause()
            vehicleField.set(signals, originalVehicle)
            ObdDashboardTelemetry.forget(prefs)
            prefs.edit().remove(Prefs.Key.OBD_ENABLED).apply()
            Dispatchers.resetMain()
        }
    }

    private companion object {
        const val TEST_ADDRESS = "00:11:22:33:44:55"
    }
}

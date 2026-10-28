package com.ruben.launcherruby.hardware.canbus

import android.app.Application
import android.content.Context
import android.content.Intent
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class TorqueAdmissionIntegrationTest {
    @Test fun repeatedSamplesRenewOnlyTheirOwnClocksWithoutRequiringVisualChanges() = runTest {
        Fixture(this).use { f ->
            f.send(arrayOf("ff100d", "ff100c"), floatArrayOf(0f, 1000f))
            val first = f.manager.state.value
            assertEquals(10_000L, f.manager.lastObdEventMs)
            assertFalse(first.torqueInstalled)
            f.now = 11_000L
            f.send(arrayOf("ff100d", "ff100c"), floatArrayOf(0f, Float.NaN))
            assertEquals(11_000L, f.manager.lastObdEventMs)
            assertEquals(11_000L, f.field("lastObdSpeedEventMs"))
            assertEquals(10_000L, f.field("lastObdRpmEventMs"))
            assertEquals(mapOf("SPEED" to 11_000L, "RPM" to 10_000L), f.field("lastObdSignalTimes"))
            assertEquals(0, f.manager.state.value.obdSpeed)
            f.now = 12_000L
            f.send(arrayOf("ff100d"), floatArrayOf(0f))
            val repeated = f.manager.state.value
            f.now = 13_000L
            f.send(arrayOf("ff100d"), floatArrayOf(0f))
            assertSame(repeated, f.manager.state.value)
            assertEquals(13_000L, f.field("lastObdSpeedEventMs"))
            f.now = 14_000L
            f.send(arrayOf("unknown", "ff100c"), floatArrayOf(1f, Float.NaN))
            assertEquals(13_000L, f.manager.lastObdEventMs)
        }
    }

    @Test fun invalidOrMismatchedPacketsCannotActivateHealthWithCanFieldsPresent() = runTest {
        Fixture(this).use { f ->
            f.seed(CarTelemetryManager.CarState(coolantTemp = 85, batteryVoltage = 14f,
                canTimedOut = false, everReceivedCan = true))
            for ((keys, values) in listOf(
                arrayOf("ff100c", "ff100d") to floatArrayOf(1000f),
                arrayOf("unknown") to floatArrayOf(1f),
                arrayOf("ff100d") to floatArrayOf(Float.NaN),
                arrayOf("ff125a", "ff125c") to floatArrayOf(6f, 7f),
                emptyArray<String>() to floatArrayOf()
            )) {
                f.send(keys, values)
                assertEquals(0L, f.manager.lastObdEventMs)
                assertTrue(f.manager.state.value.obdTimedOut)
                assertFalse(f.manager.state.value.everReceivedObd)
                assertEquals(85, f.manager.state.value.coolantTemp)
                assertTrue(f.manager.state.value.avgConsumption.isNaN())
            }
        }
    }

    private class Fixture(val test: TestScope) : AutoCloseable {
        var now = 10_000L
        private val context = RuntimeEnvironment.getApplication()
        private val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val manager: CarTelemetryManager
        init {
            prefs.edit().clear().commit()
            manager = CarTelemetryManager(context, ProfilePrefsManager(context)) { now }
            (field("scope") as CoroutineScope).cancel()
            set("scope", CoroutineScope(test.backgroundScope.coroutineContext + StandardTestDispatcher(test.testScheduler)))
            set("cachedTelemetrySourceTimeMs", now)
        }
        fun field(name: String): Any? = manager.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(manager)
        private fun set(name: String, value: Any) = manager.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(manager, value)
        @Suppress("UNCHECKED_CAST") fun seed(value: CarTelemetryManager.CarState) {
            (field("_state") as MutableStateFlow<CarTelemetryManager.CarState>).value = value
        }
        fun send(keys: Array<String>, values: FloatArray) {
            manager.onTorqueIntent(Intent("org.prowl.torque.DATA_RECEIVED").putExtra("keys", keys).putExtra("values", values))
            test.runCurrent(); test.advanceTimeBy(41L); test.runCurrent()
        }
        override fun close() { (field("scope") as CoroutineScope).cancel(); prefs.edit().clear().commit() }
    }
}

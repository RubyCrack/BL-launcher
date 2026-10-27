package com.ruben.launcherruby.hardware.canbus

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Parcel
import android.os.SystemClock
import android.view.LayoutInflater
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.state.*
import com.ruben.launcherruby.testing.DiagnosticTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.dashboard.HomeClassicDashboardController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InstantConsumptionSelectionTest {
    @Test fun callbackManagerAndClassicHandleFallbackLossAndRecovery() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext,
            DiagnosticTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as DiagnosticTestActivity
        instrumentation.runOnMainSync {
            val prefix = "consumption_test_${System.nanoTime()}_"
            val context = object : ContextWrapper(activity.applicationContext) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(name: String, mode: Int) =
                    super.getSharedPreferences(prefix + name, mode)
            }
            val prefs = ProfilePrefsManager(context)
            val manager = CarTelemetryManager(context, prefs).apply { refreshTelemetrySource() }
            val client = JancarCanBusClient
            @Suppress("UNCHECKED_CAST")
            val native = client.javaClass.getDeclaredField("_state").apply { isAccessible = true }
                .get(client) as MutableStateFlow<JancarCanBusClient.NativeCanState>
            val original = native.value
            @Suppress("UNCHECKED_CAST")
            val managerState = manager.javaClass.getDeclaredField("_state").apply { isAccessible = true }
                .get(manager) as MutableStateFlow<CarTelemetryManager.CarState>
            val torque = manager.javaClass.getDeclaredField("instantConsumptionSample").apply { isAccessible = true }
            val read = client.javaClass.getDeclaredMethod("readDashboard", Parcel::class.java,
                Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            val root = LayoutInflater.from(activity).inflate(R.layout.activity_home, null)
            activity.setContentView(root)
            val binding = ActivityHomeBinding.bind(root)
            val controller = HomeClassicDashboardController(activity, activity.lifecycleScope, binding, HomeViews()) {}
            fun callback(value: Float) {
                val parcel = Parcel.obtain()
                try {
                    listOf(1, 100, 750, 1500, 50, 0, 0).forEach(parcel::writeInt)
                    listOf(0f, 0f, 0f, value, 85f, 0f, 0f, 20f).forEach(parcel::writeFloat)
                    repeat(3) { parcel.writeInt(0) }
                    parcel.setDataPosition(0)
                    read.invoke(client, parcel, true)
                } finally { parcel.recycle() }
            }
            fun render(): InstantConsumptionResolution {
                val result = manager.resolvedInstantConsumption(SystemClock.elapsedRealtime())
                controller.renderVehicleReadings(750, result.reading)
                if (result.reading == null) assertEquals("— L/100 km", binding.txtClassicConsumption.text.toString())
                else {
                    assertTrue(binding.txtClassicConsumption.text.toString().startsWith("≈"))
                    assertEquals(ConsumptionValidation.UNVALIDATED, result.reading.validation)
                }
                return result
            }
            try {
                managerState.value = CarTelemetryManager.CarState(obdTimedOut = false)
                native.value = JancarCanBusClient.NativeCanState(fuelUnit = "L/100km")
                callback(7f)
                torque.set(manager, TorqueTelemetryParser.ConsumptionSample(6f, SystemClock.elapsedRealtime()))
                assertEquals(ConsumptionSource.TORQUE, render().reading!!.source)
                assertTrue(binding.classicConsumptionCell.tooltipText.toString().contains("Torque"))

                torque.set(manager, TorqueTelemetryParser.ConsumptionSample(6f, SystemClock.elapsedRealtime() - 5_001L))
                val fallback = render()
                assertEquals(ConsumptionAvailability.STALE, fallback.torqueStatus)
                assertEquals(ConsumptionSource.RAISE_PSA, fallback.reading!!.source)
                assertEquals(7f, fallback.reading.litersPer100Km, 0f)

                native.value = native.value.copy(connected = false)
                assertEquals(ConsumptionAvailability.DISCONNECTED, render().canStatus)
                native.value = native.value.copy(connected = true, fuelUnit = "unknown")
                assertEquals(ConsumptionAvailability.UNKNOWN_UNIT, render().canStatus)
                native.value = native.value.copy(fuelUnit = "L/100km")
                callback(-0.1f)
                assertEquals(ConsumptionAvailability.INVALID_SAMPLE, render().canStatus)
                callback(8f)
                assertEquals(8f, render().reading!!.litersPer100Km, 0f)
                native.value = native.value.copy(lastFuelSampleAtMs = SystemClock.elapsedRealtime() - 5_001L)
                assertEquals(ConsumptionAvailability.STALE, render().canStatus)
                torque.set(manager, TorqueTelemetryParser.ConsumptionSample(0f, SystemClock.elapsedRealtime()))
                assertEquals(0f, render().reading!!.litersPer100Km, 0f)
                callback(9f)
                prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_AUTOAI)
                manager.refreshTelemetrySource()
                assertEquals(ConsumptionSource.RAISE_PSA, render().reading!!.source)
                prefs.putString(Prefs.Key.TELEMETRY_SOURCE, CarTelemetryManager.SOURCE_TORQUE)
                manager.refreshTelemetrySource()
                torque.set(manager, TorqueTelemetryParser.ConsumptionSample(0f, SystemClock.elapsedRealtime() - 5_001L))
                assertEquals(ConsumptionAvailability.DISABLED, render().canStatus)
            } finally {
                native.value = original
                (manager.javaClass.getDeclaredField("scope").apply { isAccessible = true }.get(manager) as CoroutineScope).cancel()
                activity.finish()
            }
        }
    }
}

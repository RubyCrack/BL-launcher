package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import java.util.concurrent.atomic.AtomicInteger
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.lifecycle.Lifecycle
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.databinding.TabAdvancedStatusBinding
import com.ruben.launcherruby.databinding.TabAdvancedTelemetryBinding
import com.ruben.launcherruby.databinding.TabAdvancedLogsBinding
import com.ruben.launcherruby.databinding.TabAdvancedDiagnosticsBinding
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.activities.SettingsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsHealthRenderingTest {
    private fun withController(test: suspend (SettingsActivity, SettingsHealthStatusController, AtomicInteger) -> Unit) {
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            lateinit var activity: SettingsActivity
            lateinit var controller: SettingsHealthStatusController
            val scans = AtomicInteger()
            lateinit var actions: SettingsHealthActionsController
            scenario.onActivity { current ->
                activity = current
                val profiles = ProfilePrefsManager(current)
                actions = SettingsHealthActionsController(current, profiles)
                controller = SettingsHealthStatusController(current,
                    current.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE), profiles, actions,
                    collectDiagnostics = { health ->
                        check(android.os.Looper.myLooper() != android.os.Looper.getMainLooper())
                        scans.incrementAndGet()
                        LauncherDiagnostics.collect(current, current.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE), profiles, health)
                    })
            }
            runBlocking {
                withContext(Dispatchers.Main) {
                    try {
                        test(activity, controller, scans)
                    } finally {
                        actions.dismissDialogs()
                    }
                }
            }
        }
    }

    @Test fun eachPageContainsOnlyItsOwnControls() = withController { activity, _, _ ->
        val pages = listOf(
            TabAdvancedStatusBinding.inflate(activity.layoutInflater).root to R.id.rowProfileValue,
            TabAdvancedTelemetryBinding.inflate(activity.layoutInflater).root to R.id.rowMcuValue,
            TabAdvancedLogsBinding.inflate(activity.layoutInflater).root to R.id.rowCanLogValue,
            TabAdvancedDiagnosticsBinding.inflate(activity.layoutInflater).root to R.id.rowThermalValue)
        for ((root, ownId) in pages) {
            for ((_, id) in pages) assertEquals(id == ownId, root.findViewById<View>(id) != null)
        }
    }

    @Test fun telemetryNeverCollectsTheGeneralDiagnosticButStatusAndExportPageStillDo() = withController { activity, controller, scans ->
        val telemetry = TabAdvancedTelemetryBinding.inflate(activity.layoutInflater)
        repeat(20) { controller.renderTelemetry(telemetry) }
        assertEquals(0, scans.get())
        val health = LauncherEventBus.health.value
        controller.renderStatus(TabAdvancedStatusBinding.inflate(activity.layoutInflater), health)
        assertEquals(1, scans.get())
        controller.renderDiagnostics(TabAdvancedDiagnosticsBinding.inflate(activity.layoutInflater), health)
        assertEquals(2, scans.get())
    }

    @Test fun duplicateHealthDoesNotRewriteStableRowsButThermalChangesStillRender() = withController { activity, controller, _ ->
        val status = TabAdvancedStatusBinding.inflate(activity.layoutInflater)
        val telemetry = TabAdvancedTelemetryBinding.inflate(activity.layoutInflater)
        val diagnostic = TabAdvancedDiagnosticsBinding.inflate(activity.layoutInflater)
        val health = LauncherEventBus.HealthState(thermalLevel = ThermalLevel.HOT, thermalTempC = 88)
        controller.renderStatus(status, health)
        controller.bindTelemetry(telemetry)
        controller.renderTelemetry(telemetry)
        controller.bindDiagnostics(diagnostic)
        controller.renderDiagnostics(diagnostic, health)
        var writes = 0
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { writes++ }
            override fun afterTextChanged(s: Editable?) {}
        }
        listOf(status.rowProfileValue, status.rowAppValue, status.rowSystemValue, telemetry.rowMcuValue,
            diagnostic.rowThermalValue, diagnostic.rowBluetoothValue).forEach { it.addTextChangedListener(watcher) }
        repeat(20) {
            controller.renderStatus(status, health)
            controller.renderTelemetry(telemetry)
            controller.renderDiagnostics(diagnostic, health)
        }
        assertEquals(0, writes)
        controller.renderDiagnostics(diagnostic, health.copy(thermalTempC = 93))
        assertEquals(1, writes)
        assertTrue(diagnostic.rowThermalValue.text.toString().contains("93"))
    }

    @Test fun cachedTelemetryControlsRefreshWhenTheHostReturns() {
        val prefix = "health_resume_${System.nanoTime()}_"
        var job: Job? = null
        lateinit var binding: TabAdvancedTelemetryBinding
        lateinit var profiles: ProfilePrefsManager
        ActivityScenario.launch(com.ruben.launcherruby.testing.MapSettingsTestActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    val context = object : android.content.ContextWrapper(activity) {
                        override fun getApplicationContext(): Context = this
                        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
                    }
                    profiles = ProfilePrefsManager(context)
                    profiles.putString(Prefs.Key.TELEMETRY_SOURCE, "auto")
                    binding = TabAdvancedTelemetryBinding.inflate(activity.layoutInflater)
                    val controller = SettingsHealthStatusController(activity,
                        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE), profiles,
                        SettingsHealthActionsController(activity, profiles))
                    job = controller.observeTelemetry(binding)
                }
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { assertEquals("AUTO", binding.rowTelemetrySourceValue.text.toString()) }
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.onActivity {
                    profiles.putString(Prefs.Key.TELEMETRY_SOURCE, "icar")
                    assertEquals("AUTO", binding.rowTelemetrySourceValue.text.toString())
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { assertEquals("ICAR", binding.rowTelemetrySourceValue.text.toString()) }
            } finally {
                job?.cancel()
                scenario.onActivity { activity ->
                    for (name in listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")) {
                        activity.deleteSharedPreferences(prefix + name)
                    }
                }
            }
        }
    }

    @Test fun liveHealthPausesWhileStoppedAndResumesWithTheLatestTemperature() {
        val initial = LauncherEventBus.health.value
        var job: Job? = null
        lateinit var binding: TabAdvancedDiagnosticsBinding
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    val profiles = ProfilePrefsManager(activity)
                    val controller = SettingsHealthStatusController(activity,
                        activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE), profiles,
                        SettingsHealthActionsController(activity, profiles))
                    binding = TabAdvancedDiagnosticsBinding.inflate(activity.layoutInflater)
                    job = controller.observeDiagnostics(binding)
                }
                LauncherEventBus.updateThermal(ThermalLevel.HOT, 88)
                awaitText(scenario, binding.rowThermalValue, "88")
                scenario.moveToState(Lifecycle.State.CREATED)
                LauncherEventBus.updateThermal(ThermalLevel.HOT, 93)
                Thread.sleep(1_200)
                scenario.onActivity { assertTrue(binding.rowThermalValue.text.toString().contains("88")) }
                scenario.moveToState(Lifecycle.State.RESUMED)
                awaitText(scenario, binding.rowThermalValue, "93")
                scenario.onActivity { job?.cancel() }
                assertTrue(job?.isCancelled == true)
            } finally {
                job?.cancel()
                LauncherEventBus.updateThermal(initial.thermalLevel, initial.thermalTempC)
            }
        }
    }

    private fun awaitText(scenario: ActivityScenario<SettingsActivity>, view: TextView, expected: String) {
        repeat(40) {
            var matches = false
            scenario.onActivity { matches = view.text.toString().contains(expected) }
            if (matches) return
            Thread.sleep(100)
        }
        scenario.onActivity { assertTrue("Expected $expected, got ${view.text}", view.text.toString().contains(expected)) }
    }
}

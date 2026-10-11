package com.ruben.launcherruby.ui.settings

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
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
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
    private fun withController(test: suspend (SettingsActivity, SettingsHealthStatusController) -> Unit) {
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            lateinit var activity: SettingsActivity
            lateinit var controller: SettingsHealthStatusController
            lateinit var actions: SettingsHealthActionsController
            scenario.onActivity { current ->
                activity = current
                val profiles = ProfilePrefsManager(current)
                actions = SettingsHealthActionsController(current, profiles)
                controller = SettingsHealthStatusController(current,
                    current.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE), profiles, actions)
            }
            runBlocking {
                withContext(Dispatchers.Main) {
                    try {
                        test(activity, controller)
                    } finally {
                        actions.dismissDialogs()
                    }
                }
            }
        }
    }

    @Test fun eachPageUpdatesItsVisibleRowsAndLeavesOtherPagesUntouched() = withController { activity, controller ->
        val health = LauncherEventBus.HealthState(thermalLevel = ThermalLevel.HOT, thermalTempC = 88)
        for (page in SettingsHealthStatusController.AdvancedPage.values()) {
            val b = TabGeneralHealthBinding.inflate(activity.layoutInflater)
            val rows = listOf(b.rowProfileValue, b.rowMcuValue, b.rowThermalValue)
            rows.forEach { it.text = "unrendered" }
            controller.bind(b, health, page)
            assertEquals(page != SettingsHealthStatusController.AdvancedPage.STATUS,
                b.rowProfileValue.text.toString() == "unrendered")
            assertEquals(page != SettingsHealthStatusController.AdvancedPage.TELEMETRY,
                b.rowMcuValue.text.toString() == "unrendered")
            assertEquals(page != SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS,
                b.rowThermalValue.text.toString() == "unrendered")
            controller.showOnlySection(b.root, b, page)
            val visibleRow = when (page) {
                SettingsHealthStatusController.AdvancedPage.STATUS -> b.rowProfileValue
                SettingsHealthStatusController.AdvancedPage.TELEMETRY -> b.rowMcuValue
                SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS -> b.rowThermalValue
                SettingsHealthStatusController.AdvancedPage.LOGS -> b.rowCanLogValue
            }
            assertEquals(View.VISIBLE, (visibleRow.parent as View).visibility)
        }
    }

    @Test fun duplicateHealthDoesNotRewriteStableRowsButThermalChangesStillRender() = withController { activity, controller ->
        val b = TabGeneralHealthBinding.inflate(activity.layoutInflater)
        val health = LauncherEventBus.HealthState(thermalLevel = ThermalLevel.HOT, thermalTempC = 88)
        controller.bind(b, health)
        var writes = 0
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { writes++ }
            override fun afterTextChanged(s: Editable?) {}
        }
        listOf(b.rowProfileValue, b.rowAppValue, b.rowSystemValue, b.rowMcuValue,
            b.rowThermalValue, b.rowBluetoothValue).forEach { it.addTextChangedListener(watcher) }
        repeat(20) { controller.bind(b, health) }
        assertEquals(0, writes)
        controller.bind(b, health.copy(thermalTempC = 93), SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS)
        assertEquals(1, writes)
        assertTrue(b.rowThermalValue.text.toString().contains("93"))
    }

    @Test fun repeatedFilteringKeepsTheTitleAndSectionVisibilityStable() = withController { activity, controller ->
        val b = TabGeneralHealthBinding.inflate(activity.layoutInflater)
        val page = SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS
        controller.showOnlySection(b.root, b, page)
        val title = b.root.getChildAt(0) as TextView
        var writes = 0
        title.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { writes++ }
            override fun afterTextChanged(s: Editable?) {}
        })
        val visibility = (0 until b.root.childCount).map { b.root.getChildAt(it).visibility }
        repeat(20) { controller.showOnlySection(b.root, b, page) }
        assertEquals(0, writes)
        assertEquals(visibility, (0 until b.root.childCount).map { b.root.getChildAt(it).visibility })
        assertEquals("Diagnóstico", title.text.toString())
    }

    @Test fun liveHealthPausesWhileStoppedAndResumesWithTheLatestTemperature() {
        val initial = LauncherEventBus.health.value
        var job: Job? = null
        lateinit var binding: TabGeneralHealthBinding
        ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    val profiles = ProfilePrefsManager(activity)
                    val controller = SettingsHealthStatusController(activity,
                        activity.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE), profiles,
                        SettingsHealthActionsController(activity, profiles))
                    binding = TabGeneralHealthBinding.inflate(activity.layoutInflater)
                    job = controller.startLiveUpdates(binding, page = SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS) { }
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

package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.view.View
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFeaturesDashboardBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsEffectsRenderingTest {
    @Test fun dashboardSelectionAndCachedRefreshPreserveBothProfilesEffects() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val prefix = "effects_test_${System.nanoTime()}_"
                val context = object : ContextWrapper(activity) {
                    override fun getApplicationContext(): Context = this
                    override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
                }
                val profiles = ProfilePrefsManager(context)
                val picker = object : ActivityResultLauncher<Array<String>>() {
                    override fun launch(input: Array<String>, options: ActivityOptionsCompat?) = Unit
                    override fun unregister() = Unit
                    override fun getContract(): ActivityResultContract<Array<String>, Uri?> = ActivityResultContracts.OpenDocument()
                }
                try {
                    for ((profile, enabled) in listOf("PAPA" to false, "RUBEN" to true)) {
                        profiles.setActiveProfile(profile)
                        profiles.putString(Prefs.Key.DASHBOARD_TIPO, "classic")
                        profiles.putBoolean(Prefs.Key.NEON_GLOW_ON, enabled)
                        profiles.putBoolean(Prefs.Key.METAL_GLOW_ON, !enabled)
                        profiles.putBoolean(Prefs.Key.THERMAL_GLOW_ON, enabled)
                        val controller = SettingsThemeController(activity, profiles, SettingsUiStyler(activity, profiles), null, {}, { _, _ -> }, picker)
                        val binding = TabFeaturesDashboardBinding.inflate(activity.layoutInflater)
                        controller.bindDashboard(binding)
                        fun check(dashboard: String) {
                            assertEquals(if (dashboard == "card") View.VISIBLE else View.GONE, binding.rowNeonGlow.visibility)
                            assertEquals(if (dashboard == "performance") View.VISIBLE else View.GONE, binding.rowMetalGlow.visibility)
                            assertEquals(if (dashboard == "performance") View.GONE else View.VISIBLE, binding.rowThermalGlow.visibility)
                            assertEquals(enabled, profiles.getBoolean(Prefs.Key.NEON_GLOW_ON, !enabled))
                            assertEquals(!enabled, profiles.getBoolean(Prefs.Key.METAL_GLOW_ON, enabled))
                            assertEquals(enabled, profiles.getBoolean(Prefs.Key.THERMAL_GLOW_ON, !enabled))
                        }
                        check("classic")
                        binding.cardCardDashboard.performClick(); check("card")
                        binding.cardPerformanceDashboard.performClick(); check("performance")
                        // Cached Effects may be reopened after another dashboard tab changed the preference.
                        profiles.putString(Prefs.Key.DASHBOARD_TIPO, "classic")
                        controller.refreshDashboardEffectsVisibility(binding); check("classic")
                        binding.dashboardEffectToggles.visibility = View.GONE
                        controller.refreshDashboardEffectsVisibility(binding)
                        assertEquals(View.GONE, binding.dashboardEffectToggles.visibility)
                        assertEquals(enabled, binding.switchNeonGlow.isChecked)
                        assertEquals(!enabled, binding.switchMetalGlow.isChecked)
                    }
                    profiles.setActiveProfile("PAPA")
                    assertFalse(profiles.getBoolean(Prefs.Key.NEON_GLOW_ON, true))
                    profiles.setActiveProfile("RUBEN")
                    assertTrue(profiles.getBoolean(Prefs.Key.NEON_GLOW_ON, false))
                } finally {
                    for (name in listOf(Prefs.FILE, "${Prefs.FILE}_profile_papa", "${Prefs.FILE}_profile_ruben")) activity.deleteSharedPreferences(prefix + name)
                }
            }
        }
    }
}

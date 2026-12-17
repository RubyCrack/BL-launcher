package com.ruben.launcherruby.ui.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.view.View
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.prefs.dashboardStyle
import com.ruben.launcherruby.databinding.TabAppearanceDashboardEffectsBinding
import com.ruben.launcherruby.databinding.TabFeaturesDashboardBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.views.AnimatedGradientView
import com.ruben.launcherruby.R
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsEffectsRenderingTest {
    @Test fun changingGraphicsQualityUpdatesTheRunningSettingsGradient() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = ProfilePrefsManager(context)
        val keys = listOf(Prefs.Key.UI_THEME, Prefs.Key.MODO_OSCURO, Prefs.Key.DASHBOARD_TIPO,
            Prefs.Key.MOTION_MODE, Prefs.Key.GRAPHICS_QUALITY)
        val saved = keys.associateWith(prefs::getNullableString)
        val wasMinimal = prefs.getBoolean(Prefs.Key.CARD_MINIMAL, false)
        try {
            prefs.putString(Prefs.Key.UI_THEME, "Dark")
            prefs.putString(Prefs.Key.MODO_OSCURO, "dark")
            prefs.putString(Prefs.Key.DASHBOARD_TIPO, "card")
            prefs.putString(Prefs.Key.MOTION_MODE, "high")
            prefs.putBoolean(Prefs.Key.CARD_MINIMAL, false)
            val intent = Intent(context, SettingsActivity::class.java)
                .putExtra("settings_section", "appearance").putExtra("settings_tab", "effects")
            ActivityScenario.launch<SettingsActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    val background = activity.findViewById<AnimatedGradientView>(R.id.animatedBackground)
                    assertTrue(background.isAnimating)
                    activity.findViewById<View>(R.id.tabDashboardEffects).performClick()
                    activity.findViewById<View>(R.id.btnGraphicsQualityMinimal).performClick()
                    assertFalse(background.isAnimating)
                    activity.findViewById<View>(R.id.btnGraphicsQualityStandard).performClick()
                    assertTrue(background.isAnimating)
                }
            }
        } finally {
            saved.forEach { (key, value) -> if (value == null) prefs.remove(key) else prefs.putString(key, value) }
            prefs.putBoolean(Prefs.Key.CARD_MINIMAL, wasMinimal)
        }
    }


    @Test fun dashboardSelectionAndCachedRefreshPreserveBothProfilesEffects() {
        ActivityScenario.launch(MapSettingsTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val prefix = "effects_test_${System.nanoTime()}_"
                val context = object : ContextWrapper(activity) {
                    override fun getApplicationContext(): Context = this
                    override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences(prefix + name, mode)
                }
                val profiles = ProfilePrefsManager(context)

                try {
                    for ((profile, enabled) in listOf("PAPA" to false, "RUBEN" to true)) {
                        profiles.setActiveProfile(profile)
                        profiles.putString(Prefs.Key.DASHBOARD_TIPO, "classic")
                        profiles.putBoolean(Prefs.Key.NEON_GLOW_ON, enabled)
                        profiles.putBoolean(Prefs.Key.METAL_GLOW_ON, !enabled)
                        profiles.putBoolean(Prefs.Key.THERMAL_GLOW_ON, enabled)
                        val appearanceChanges = mutableListOf<String>()
                        val controller = SettingsThemeController(activity, profiles, SettingsUiStyler(activity, profiles), null, {}) {
                            val dashboard = profiles.getString(Prefs.Key.DASHBOARD_TIPO, "")
                            appearanceChanges += profiles.dashboardStyle(dashboard)
                        }
                        profiles.putBoolean(Prefs.Key.PERFORMANCE_MINIMAL, false)
                        val home = TabFeaturesDashboardBinding.inflate(activity.layoutInflater)
                        val effects = TabAppearanceDashboardEffectsBinding.inflate(activity.layoutInflater)
                        controller.bindDashboard(home)
                        controller.bindDashboardEffects(effects)
                        fun check(dashboard: String) {
                            assertEquals(dashboard, profiles.getString(Prefs.Key.DASHBOARD_TIPO, ""))
                            assertEquals(if (dashboard == "card") View.VISIBLE else View.GONE, effects.rowNeonGlow.visibility)
                            assertEquals(if (dashboard == "performance") View.VISIBLE else View.GONE, effects.rowMetalGlow.visibility)
                            assertEquals(if (dashboard == "performance") View.GONE else View.VISIBLE, effects.rowThermalGlow.visibility)
                            assertEquals(enabled, profiles.getBoolean(Prefs.Key.NEON_GLOW_ON, !enabled))
                            assertEquals(!enabled, profiles.getBoolean(Prefs.Key.METAL_GLOW_ON, enabled))
                            assertEquals(enabled, profiles.getBoolean(Prefs.Key.THERMAL_GLOW_ON, !enabled))
                        }
                        check("classic")
                        home.cardCardDashboard.performClick()
                        controller.refreshDashboardEffectsVisibility(effects)
                        check("card")
                        home.cardPerformanceDashboard.performClick()
                        controller.refreshDashboardEffectsVisibility(effects)
                        check("performance")
                        assertEquals(2, appearanceChanges.size)
                        effects.btnGraphicsQualityMinimal.performClick()
                        assertEquals(3, appearanceChanges.size)
                        assertEquals("minimal", appearanceChanges.last())
                        // Cached Effects may be reopened after another dashboard tab changed the preference.
                        profiles.putString(Prefs.Key.DASHBOARD_TIPO, "classic")
                        controller.refreshDashboardEffectsVisibility(effects); check("classic")
                        effects.dashboardEffectToggles.visibility = View.GONE
                        controller.refreshDashboardEffectsVisibility(effects)
                        assertEquals(View.GONE, effects.dashboardEffectToggles.visibility)
                        assertEquals(enabled, effects.switchNeonGlow.isChecked)
                        assertEquals(!enabled, effects.switchMetalGlow.isChecked)
                        assertEquals(enabled, effects.switchThermalGlow.isChecked)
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

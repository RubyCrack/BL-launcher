package com.ruben.launcherruby.ui.settings

import android.app.Application
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabAppearanceDashboardEffectsBinding
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsDashboardEffectsTest {
    @Test fun standardAndEnhancedKeepGlowsWhileMinimalDisablesWithoutLosingStoredChoices() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        host.get().setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        try {
            val activity = host.get()
            val prefs = ProfilePrefsManager(activity)

            val controller = SettingsThemeController(activity, prefs, SettingsUiStyler(activity, prefs),
                null, {})
            for (dashboard in listOf("classic", "card", "performance")) {
                prefs.putString(Prefs.Key.DASHBOARD_TIPO, dashboard)
                prefs.putString(Prefs.Key.GRAPHICS_QUALITY, "enhanced")
                prefs.putBoolean(Prefs.Key.CLASSIC_MINIMAL, false)
                prefs.putBoolean(Prefs.Key.CARD_MINIMAL, false)
                prefs.putBoolean(Prefs.Key.PERFORMANCE_MINIMAL, false)
                prefs.putBoolean(Prefs.Key.NEON_GLOW_ON, true)
                prefs.putBoolean(Prefs.Key.METAL_GLOW_ON, true)
                prefs.putBoolean(Prefs.Key.THERMAL_GLOW_ON, true)
                val binding = TabAppearanceDashboardEffectsBinding.inflate(activity.layoutInflater)
                controller.bindDashboardEffects(binding)
                assertTrue(binding.switchNeonGlow.isEnabled)
                assertTrue(binding.switchMetalGlow.isEnabled)
                binding.btnGraphicsQualityMinimal.performClick()
                assertFalse(binding.switchNeonGlow.isEnabled)
                assertFalse(binding.switchMetalGlow.isEnabled)
                assertFalse(binding.switchThermalGlow.isEnabled)
                binding.btnGraphicsQualityStandard.performClick()
                assertTrue(binding.switchNeonGlow.isEnabled)
                assertTrue(binding.switchMetalGlow.isEnabled)
                assertTrue(binding.switchNeonGlow.isChecked)
                assertTrue(binding.switchMetalGlow.isChecked)
                assertTrue(binding.switchThermalGlow.isChecked)
                binding.btnGraphicsQualityEnhanced.performClick()
                assertTrue(binding.switchNeonGlow.isEnabled)
                assertTrue(binding.switchMetalGlow.isEnabled)
                assertTrue(prefs.getBoolean(Prefs.Key.NEON_GLOW_ON, false))
                assertTrue(prefs.getBoolean(Prefs.Key.METAL_GLOW_ON, false))
                assertTrue(binding.switchThermalGlow.isEnabled)
                assertTrue(prefs.getBoolean(Prefs.Key.THERMAL_GLOW_ON, false))
            }
        } finally { host.pause().stop().destroy() }
    }
}

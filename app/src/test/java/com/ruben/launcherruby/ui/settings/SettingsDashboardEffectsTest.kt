package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.net.Uri
import android.widget.ImageView
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityOptionsCompat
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
    @Test fun matteStyleDisablesGlowsWithoutLosingStoredChoices() {
        val host = Robolectric.buildActivity(AppCompatActivity::class.java)
        host.get().setTheme(R.style.Theme_LauncherRuby)
        host.setup()
        try {
            val activity = host.get()
            val prefs = ProfilePrefsManager(activity)
            val picker = object : ActivityResultLauncher<Array<String>>() {
                override fun launch(input: Array<String>, options: ActivityOptionsCompat?) = Unit
                override fun unregister() = Unit
                override fun getContract(): ActivityResultContract<Array<String>, Uri?> = ActivityResultContracts.OpenDocument()
            }
            val controller = SettingsThemeController(activity, prefs, SettingsUiStyler(activity, prefs),
                null, {}, { _: String, _: ImageView -> }, picker, {})
            for (dashboard in listOf("card", "performance")) {
                prefs.putString(Prefs.Key.DASHBOARD_TIPO, dashboard)
                prefs.putString(Prefs.Key.GRAPHICS_QUALITY, "enhanced")
                prefs.putBoolean(Prefs.Key.NEON_GLOW_ON, true)
                prefs.putBoolean(Prefs.Key.METAL_GLOW_ON, true)
                val binding = TabAppearanceDashboardEffectsBinding.inflate(activity.layoutInflater)
                controller.bindDashboardEffects(binding)
                assertFalse(binding.switchNeonGlow.isEnabled)
                assertFalse(binding.switchMetalGlow.isEnabled)
                binding.btnGraphicsQualityStandard.performClick()
                assertTrue(binding.switchNeonGlow.isEnabled)
                assertTrue(binding.switchMetalGlow.isEnabled)
                assertTrue(binding.switchNeonGlow.isChecked)
                assertTrue(binding.switchMetalGlow.isChecked)
                binding.btnGraphicsQualityEnhanced.performClick()
                assertFalse(binding.switchNeonGlow.isEnabled)
                assertFalse(binding.switchMetalGlow.isEnabled)
                assertTrue(prefs.getBoolean(Prefs.Key.NEON_GLOW_ON, false))
                assertTrue(prefs.getBoolean(Prefs.Key.METAL_GLOW_ON, false))
                assertTrue(binding.switchThermalGlow.isEnabled)
            }
        } finally { host.pause().stop().destroy() }
    }
}

package com.ruben.launcherruby.ui.settings

import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.SectionFunctionsBinding
import com.ruben.launcherruby.databinding.TabDisplayGpsBinding
import com.ruben.launcherruby.databinding.TabDisplayUnitBinding
import com.ruben.launcherruby.databinding.TabFeaturesAutomationBinding
import com.ruben.launcherruby.databinding.TabFunctionsMusicPlaybackBinding
import com.ruben.launcherruby.databinding.TabFeaturesGeneralBinding

internal class SettingsFunctionsSectionController(
    private val activity: AppCompatActivity,
    private val rootContainer: FrameLayout,
    private val tabHost: SettingsTabHostController,
    private val profilePrefs: ProfilePrefsManager,
    private val featuresController: SettingsFeaturesController,
    private val musicController: SettingsMusicController,
    private val spotifyController: () -> SettingsSpotifyController,
    private val gpsController: SettingsGpsController,
    private val styler: SettingsUiStyler,
    private val updateTab: (TextView, Boolean) -> Unit,
    private val updateButton: (TextView?, Boolean) -> Unit,
    private val onTabChanged: (String) -> Unit
) {
    fun show(initialTab: String) {
        rootContainer.removeAllViews()
        val section = SectionFunctionsBinding.inflate(
            activity.layoutInflater,
            rootContainer,
            false
        )
        val tabs = mapOf(
            "music" to section.tabFunctionsMusic,
            "apps" to section.tabFunctionsApps,
            "automation" to section.tabFunctionsAutomation,
            "driving" to section.tabFunctionsDriving,
            "location" to section.tabFunctionsLocation
        )

        fun select(key: String) {
            val resolved = key.takeIf { it in tabs } ?: "apps"
            tabs.forEach { (tabKey, view) -> updateTab(view, tabKey == resolved) }
            onTabChanged(resolved)
            when (resolved) {
                "music" -> showMusic(section.functionsContent)
                "automation" -> showAutomation(section.functionsContent)
                "driving" -> showUnits(section.functionsContent)
                "location" -> showGps(section.functionsContent)
                else -> showApps(section.functionsContent)
            }
        }

        tabs.forEach { (key, view) -> view.setOnClickListener { select(key) } }
        select(initialTab)
        rootContainer.addView(section.root)
        styler.applyLightThemeContrast(section.root)
    }

    private fun showApps(container: FrameLayout) {
        tabHost.show(container, "feat_gen", R.layout.tab_features_general,
            onShow = { view -> featuresController.bindFeaturesGen(TabFeaturesGeneralBinding.bind(view)) },
            init = {})
    }

    private fun showMusic(container: FrameLayout) {
        tabHost.show(
            container,
            "functions_music_playback",
            R.layout.tab_functions_music_playback,
            onShow = { view ->
                musicController.onShowPlayback(TabFunctionsMusicPlaybackBinding.bind(view))
                spotifyController().onShow(TabFunctionsMusicPlaybackBinding.bind(view))
            },
            init = { view ->
                musicController.bindPlayback(TabFunctionsMusicPlaybackBinding.bind(view))
            }
        )
    }

    private fun showAutomation(container: FrameLayout) {
        tabHost.show(container, "feat_aut", R.layout.tab_features_automation,
            onShow = { view -> featuresController.bindAutomation(TabFeaturesAutomationBinding.bind(view)) },
            init = {})
    }

    private fun showGps(container: FrameLayout) {
        tabHost.show(container, "disp_gps", R.layout.tab_display_gps,
            onShow = { view -> gpsController.onShow(TabDisplayGpsBinding.bind(view)) },
            init = { view -> gpsController.bind(TabDisplayGpsBinding.bind(view)) })
    }

    private fun showUnits(container: FrameLayout) {
        tabHost.show(container, "disp_unit", R.layout.tab_display_unit) { view ->
            val binding = TabDisplayUnitBinding.bind(view)
            bindButtonPair(binding.btn12h, binding.btn24h, Prefs.Key.FORMATO_HORA, "12", "24", Prefs.Default.FORMATO_HORA)
            bindButtonPair(binding.btnKm, binding.btnMile, Prefs.Key.UNIDAD_VEL, "km", "mi", Prefs.Default.UNIDAD_VEL)
            bindButtonPair(binding.btnCelsius, binding.btnFahrenheit, Prefs.Key.UNIDAD_TEMP, "C", "F", Prefs.Default.UNIDAD_TEMP)
        }
    }

    private fun bindButtonPair(
        first: TextView,
        second: TextView,
        key: String,
        firstValue: String,
        secondValue: String,
        defaultValue: String = firstValue
    ) {
        fun select(value: String, persist: Boolean) {
            if (persist) profilePrefs.putString(key, value)
            updateButton(first, value == firstValue)
            updateButton(second, value == secondValue)
        }
        select(profilePrefs.getString(key, defaultValue), false)
        first.setOnClickListener { select(firstValue, true) }
        second.setOnClickListener { select(secondValue, true) }
    }
}

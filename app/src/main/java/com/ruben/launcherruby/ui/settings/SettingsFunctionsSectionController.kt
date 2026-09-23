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
import com.ruben.launcherruby.databinding.TabFeaturesMusicBinding
import com.ruben.launcherruby.databinding.TabFunctionsDrivingBinding
import com.ruben.launcherruby.databinding.TabFeaturesDriverBinding
import com.ruben.launcherruby.databinding.TabFeaturesGeneralBinding

internal class SettingsFunctionsSectionController(
    private val activity: AppCompatActivity,
    private val rootContainer: FrameLayout,
    private val tabHost: SettingsTabHostController,
    private val profilePrefs: ProfilePrefsManager,
    private val featuresController: SettingsFeaturesController,
    private val musicController: SettingsMusicController,
    private val gpsController: SettingsGpsController,
    private val styler: SettingsUiStyler,
    private val updateTab: (TextView, Boolean) -> Unit,
    private val updateButton: (TextView?, Boolean) -> Unit,
    private val onTabChanged: (String) -> Unit
) {
    private var activeTab = "apps"
    private var drivingSubtab = "assistant"

    fun show(initialTab: String, nestedTab: String? = null) {
        if (initialTab == "driving" && nestedTab != null) drivingSubtab = nestedTab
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
            activeTab = resolved
            tabs.forEach { (tabKey, view) -> updateTab(view, tabKey == resolved) }
            onTabChanged(resolved)
            when (resolved) {
                "music" -> showMusic(section.functionsContent)
                "automation" -> showAutomation(section.functionsContent)
                "driving" -> showDriving(section.functionsContent)
                "location" -> showGps(section.functionsContent)
                else -> showApps(section.functionsContent)
            }
        }

        tabs.forEach { (key, view) -> view.setOnClickListener { select(key) } }
        select(initialTab)
        rootContainer.addView(section.root)
        styler.applyLightThemeContrast(section.root)
    }

    fun currentNestedTab(): String? = drivingSubtab.takeIf { activeTab == "driving" }

    private fun showApps(container: FrameLayout) {
        tabHost.show(container, "feat_gen", R.layout.tab_features_general) { view ->
            featuresController.bindFeaturesGen(TabFeaturesGeneralBinding.bind(view))
        }
    }

    private fun showMusic(container: FrameLayout) {
        tabHost.show(
            container,
            "feat_mus",
            R.layout.tab_features_music,
            onShow = { view ->
                musicController.onShow(TabFeaturesMusicBinding.bind(view))
                null
            },
            init = { view -> musicController.bind(TabFeaturesMusicBinding.bind(view)) }
        )
    }

    private fun showAutomation(container: FrameLayout) {
        tabHost.show(container, "feat_aut", R.layout.tab_features_automation) { view ->
            featuresController.bindAutomation(TabFeaturesAutomationBinding.bind(view))
        }
    }

    private fun showGps(container: FrameLayout) {
        tabHost.show(container, "disp_gps", R.layout.tab_display_gps) { view ->
            gpsController.bind(TabDisplayGpsBinding.bind(view))
        }
    }

    private fun showDriving(container: FrameLayout) {
        tabHost.show(container, "functions_driving", R.layout.tab_functions_driving) { view ->
            val group = TabFunctionsDrivingBinding.bind(view)
            fun select(assistant: Boolean) {
                drivingSubtab = if (assistant) "assistant" else "units"
                updateTab(group.tabAssistant, assistant)
                updateTab(group.tabUnits, !assistant)
                if (assistant) showDriver(group.drivingContent) else showUnits(group.drivingContent)
                onTabChanged("driving")
            }
            group.tabAssistant.setOnClickListener { select(true) }
            group.tabUnits.setOnClickListener { select(false) }
            select(drivingSubtab != "units")
        }
    }

    private fun showDriver(container: FrameLayout) {
        tabHost.show(container, "feat_drv", R.layout.tab_features_driver) { view ->
            featuresController.bindDriver(TabFeaturesDriverBinding.bind(view))
        }
    }

    private fun showUnits(container: FrameLayout) {
        tabHost.show(container, "disp_unit", R.layout.tab_display_unit) { view ->
            val binding = TabDisplayUnitBinding.bind(view)
            bindButtonPair(binding.btn12h, binding.btn24h, Prefs.Key.FORMATO_HORA, "12", "24")
            bindButtonPair(binding.btnKm, binding.btnMile, Prefs.Key.UNIDAD_VEL, "km", "mi")
            bindButtonPair(binding.btnCelsius, binding.btnFahrenheit, Prefs.Key.UNIDAD_TEMP, "C", "F")
        }
    }

    private fun bindButtonPair(
        first: TextView,
        second: TextView,
        key: String,
        firstValue: String,
        secondValue: String
    ) {
        fun select(value: String, persist: Boolean) {
            if (persist) profilePrefs.putString(key, value)
            updateButton(first, value == firstValue)
            updateButton(second, value == secondValue)
        }
        select(profilePrefs.getString(key, firstValue), false)
        first.setOnClickListener { select(firstValue, true) }
        second.setOnClickListener { select(secondValue, true) }
    }
}

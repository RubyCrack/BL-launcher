package com.ruben.launcherruby.ui.settings

import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.LauncherDiagnostics
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.databinding.SectionAdvancedBinding
import com.ruben.launcherruby.databinding.SectionSystemBinding
import com.ruben.launcherruby.databinding.TabAdvancedAndroidTweaksBinding
import com.ruben.launcherruby.databinding.TabGeneralAboutBinding
import com.ruben.launcherruby.databinding.TabGeneralExitBinding
import com.ruben.launcherruby.databinding.TabGeneralHealthBinding
import com.ruben.launcherruby.databinding.TabGeneralPermisosBinding
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.ui.settings.tweaks.SettingsAndroidTweaksController

internal class SettingsSystemSectionController(
    private val activity: AppCompatActivity,
    private val rootContainer: FrameLayout,
    private val tabHost: SettingsTabHostController,
    private val generalController: SettingsGeneralController,
    private val permissionsController: SettingsPermissionsController,
    private val healthController: SettingsHealthStatusController,
    private val canLogController: SettingsCanLogController,
    private val androidTweaksController: SettingsAndroidTweaksController,
    private val styler: SettingsUiStyler,
    private val updateTab: (TextView, Boolean) -> Unit,
    private val onTabChanged: (String) -> Unit
) {
    fun showSystem(initialTab: String) {
        rootContainer.removeAllViews()
        val section = SectionSystemBinding.inflate(activity.layoutInflater, rootContainer, false)
        val tabs = mapOf(
            "permissions" to section.tabSystemPermissions,
            "update" to section.tabSystemUpdate,
            "about" to section.tabSystemAbout,
            "actions" to section.tabSystemActions
        )

        fun select(key: String) {
            generalController.onErrorViewerHidden()
            val resolved = key.takeIf { it in tabs } ?: "about"
            onTabChanged(resolved)
            tabs.forEach { (tabKey, view) -> updateTab(view, tabKey == resolved) }
            when (resolved) {
                "permissions" -> showPermissions(section.systemContent)
                "update" -> showUpdate(section.systemContent)
                "actions" -> showActions(section.systemContent)
                else -> showAbout(section.systemContent)
            }
        }

        tabs.forEach { (key, view) -> view.setOnClickListener { select(key) } }
        select(initialTab)
        rootContainer.addView(section.root)
        styler.applyLightThemeContrast(section.root)
    }

    fun showAdvanced(initialTab: String) {
        rootContainer.removeAllViews()
        val section = SectionAdvancedBinding.inflate(activity.layoutInflater, rootContainer, false)
        val tabs = mapOf(
            "status" to section.tabAdvancedStatus,
            "telemetry" to section.tabAdvancedTelemetry,
            "logs" to section.tabAdvancedLogs,
            "diagnostics" to section.tabAdvancedDiagnostics,
            "tweaks" to section.tabAdvancedTweaks
        )

        fun select(key: String) {
            val resolved = key.takeIf { it in tabs } ?: "status"
            onTabChanged(resolved)
            tabs.forEach { (tabKey, view) -> updateTab(view, tabKey == resolved) }
            if (resolved == "tweaks") {
                showAndroidTweaks(section.advancedContent)
            } else {
                val page = when (resolved) {
                    "telemetry" -> SettingsHealthStatusController.AdvancedPage.TELEMETRY
                    "logs" -> SettingsHealthStatusController.AdvancedPage.LOGS
                    "diagnostics" -> SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS
                    else -> SettingsHealthStatusController.AdvancedPage.STATUS
                }
                showAdvancedPage(section.advancedContent, resolved, page)
            }
        }

        tabs.forEach { (key, view) -> view.setOnClickListener { select(key) } }
        select(initialTab)
        rootContainer.addView(section.root)
        styler.applyLightThemeContrast(section.root)
    }

    private fun showAbout(container: FrameLayout) {
        tabHost.show(
            container,
            "gen_about",
            R.layout.tab_general_about,
            onShow = {
                generalController.onErrorViewerShown()
                null
            },
            init = { view ->
                generalController.bindAbout(TabGeneralAboutBinding.bind(view))
            }
        )
    }

    private fun showUpdate(container: FrameLayout) {
        tabHost.show(
            container,
            "gen_update",
            R.layout.tab_general_update,
            onShow = { view -> generalController.observeUpdate(TabGeneralUpdateBinding.bind(view)) },
            init = { view -> generalController.bindUpdate(TabGeneralUpdateBinding.bind(view)) }
        )
    }

    private fun showActions(container: FrameLayout) {
        tabHost.show(container, "gen_exit", R.layout.tab_general_exit) { view ->
            generalController.bindExit(TabGeneralExitBinding.bind(view))
        }
    }

    private fun showPermissions(container: FrameLayout) {
        tabHost.show(container, "gen_permisos", R.layout.tab_general_permisos,
            onShow = { view ->
                permissionsController.bind(TabGeneralPermisosBinding.bind(view))
                null
            }, init = { })
    }

    private fun showAndroidTweaks(container: FrameLayout) {
        tabHost.show(
            container,
            "advanced_tweaks",
            R.layout.tab_advanced_android_tweaks,
            onShow = {
                androidTweaksController.refresh()
                null
            },
            init = { androidTweaksController.bind(TabAdvancedAndroidTweaksBinding.bind(it)) }
        )
    }

    private fun showAdvancedPage(
        container: FrameLayout,
        key: String,
        page: SettingsHealthStatusController.AdvancedPage
    ) {
        tabHost.show(
            container,
            "advanced_$key",
            R.layout.tab_general_health,
            onShow = { view ->
                val binding = TabGeneralHealthBinding.bind(view)
                LauncherDiagnostics.invalidateStaticCache()
                healthController.bind(binding, LauncherEventBus.health.value, page)
                if (page == SettingsHealthStatusController.AdvancedPage.LOGS ||
                    page == SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS
                ) {
                    canLogController.bind(binding)
                }
                healthController.showOnlySection(view, binding, page)
                healthController.startLiveUpdates(
                    binding = binding,
                    page = page,
                    monitorResources = page == SettingsHealthStatusController.AdvancedPage.DIAGNOSTICS
                ) { state ->
                    canLogController.updateCanLogState(binding, state)
                    healthController.showOnlySection(view, binding, page)
                }
            },
            init = { }
        )
    }
}

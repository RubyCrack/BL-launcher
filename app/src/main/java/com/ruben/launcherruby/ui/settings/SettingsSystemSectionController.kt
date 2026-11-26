package com.ruben.launcherruby.ui.settings

import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.SectionAdvancedBinding
import com.ruben.launcherruby.databinding.SectionSystemBinding
import com.ruben.launcherruby.databinding.TabAdvancedAndroidTweaksBinding
import com.ruben.launcherruby.databinding.TabGeneralAboutBinding
import com.ruben.launcherruby.databinding.TabGeneralExitBinding
import com.ruben.launcherruby.databinding.TabAdvancedStatusBinding
import com.ruben.launcherruby.databinding.TabAdvancedTelemetryBinding
import com.ruben.launcherruby.databinding.TabAdvancedLogsBinding
import com.ruben.launcherruby.databinding.TabAdvancedDiagnosticsBinding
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
            generalController.cancelInstallRequest()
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
            when (resolved) {
                "tweaks" -> showAndroidTweaks(section.advancedContent)
                "telemetry" -> showTelemetry(section.advancedContent)
                "logs" -> showLogs(section.advancedContent)
                "diagnostics" -> showDiagnostics(section.advancedContent)
                else -> showStatus(section.advancedContent)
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
            onShow = { view ->
                generalController.onErrorViewerShown()
                generalController.refrescarContadorErrores(TabGeneralAboutBinding.bind(view))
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

    private fun showStatus(container: FrameLayout) {
        tabHost.show(container, "advanced_status", R.layout.tab_advanced_status,
            onShow = { healthController.observeStatus(TabAdvancedStatusBinding.bind(it)) }, init = {})
    }

    private fun showTelemetry(container: FrameLayout) {
        tabHost.show(container, "advanced_telemetry", R.layout.tab_advanced_telemetry,
            onShow = { healthController.observeTelemetry(TabAdvancedTelemetryBinding.bind(it)) },
            init = {})
    }

    private fun showLogs(container: FrameLayout) {
        tabHost.show(container, "advanced_logs", R.layout.tab_advanced_logs,
            onShow = { canLogController.observe(TabAdvancedLogsBinding.bind(it), activity) },
            init = { canLogController.bind(TabAdvancedLogsBinding.bind(it)) })
    }

    private fun showDiagnostics(container: FrameLayout) {
        tabHost.show(container, "advanced_diagnostics", R.layout.tab_advanced_diagnostics,
            onShow = { healthController.observeDiagnostics(TabAdvancedDiagnosticsBinding.bind(it)) },
            init = {
                val binding = TabAdvancedDiagnosticsBinding.bind(it)
                canLogController.bindDiagnostics(binding)
            })
    }
}

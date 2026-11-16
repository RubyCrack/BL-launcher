package com.ruben.launcherruby.ui.settings

import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.SectionConnectionsBinding
import com.ruben.launcherruby.databinding.TabConnectionsWifiBinding
import com.ruben.launcherruby.databinding.TabConnectionsObdBinding
import com.ruben.launcherruby.databinding.TabGeneralRadioBinding

internal class SettingsConnectionsSectionController(
    private val activity: AppCompatActivity,
    private val rootContainer: FrameLayout,
    private val tabHost: SettingsTabHostController,
    private val generalController: SettingsGeneralController,
    private val wifiController: SettingsWifiController,
    private val obdController: SettingsObdController,
    private val styler: SettingsUiStyler,
    private val updateTab: (TextView, Boolean) -> Unit,
    private val onTabChanged: (String) -> Unit
) {
    private var state = SettingsConnectionsState()
    private var binding: SectionConnectionsBinding? = null

    fun show(initialTab: String) {
        onPause()
        releaseTabListeners(binding)
        state = SettingsConnectionsState(state.selectedTab)
        rootContainer.removeAllViews()
        val section = SectionConnectionsBinding.inflate(
            activity.layoutInflater,
            rootContainer,
            false
        )
        binding = section

        section.tabWifi.setOnClickListener { select(SettingsConnectionTab.WIFI) }
        section.tabRadio.setOnClickListener { select(SettingsConnectionTab.RADIO) }
        section.tabObd.setOnClickListener { select(SettingsConnectionTab.OBD) }

        applySelection(section, resolveTab(initialTab), state.select(resolveTab(initialTab)))
        rootContainer.addView(section.root)
        styler.applyLightThemeContrast(section.root)
    }

    fun onPause() {
        val section = binding ?: return
        applyActions(section, state.onPause())
    }

    fun onResume() {
        val section = binding ?: return
        applyActions(section, state.onResume())
    }

    fun clear() {
        onPause()
        releaseTabListeners(binding)
        state = SettingsConnectionsState(state.selectedTab)
        binding = null
        tabHost.invalidate(CONNECTIONS_WIFI_CACHE_KEY)
    }

    private fun releaseTabListeners(section: SectionConnectionsBinding?) {
        section ?: return
        section.tabWifi.setOnClickListener(null)
        section.tabRadio.setOnClickListener(null)
        section.tabObd.setOnClickListener(null)
    }

    private fun select(tab: SettingsConnectionTab) {
        val section = binding ?: return
        applySelection(section, tab, state.select(tab))
    }

    private fun applySelection(
        section: SectionConnectionsBinding,
        tab: SettingsConnectionTab,
        actions: List<SettingsConnectionsAction>
    ) {
        updateTab(section.tabWifi, tab == SettingsConnectionTab.WIFI)
        updateTab(section.tabRadio, tab == SettingsConnectionTab.RADIO)
        updateTab(section.tabObd, tab == SettingsConnectionTab.OBD)
        onTabChanged(tab.routeKey)
        applyActions(section, actions)
    }

    private fun applyActions(
        section: SectionConnectionsBinding,
        actions: List<SettingsConnectionsAction>
    ) {
        actions.forEach { action ->
            when (action) {
                SettingsConnectionsAction.STOP_WIFI -> wifiController.pauseSection()
                SettingsConnectionsAction.SHOW_WIFI -> showWifi(section.connectionsContenido)
                SettingsConnectionsAction.SHOW_RADIO -> showRadio(section.connectionsContenido)
                SettingsConnectionsAction.STOP_OBD -> obdController.pause()
                SettingsConnectionsAction.SHOW_OBD -> showObd(section.connectionsContenido)
            }
        }
    }

    private fun showWifi(container: FrameLayout) {
        tabHost.show(
            container,
            CONNECTIONS_WIFI_CACHE_KEY,
            R.layout.tab_connections_wifi,
            onShow = { view ->
                wifiController.bind(TabConnectionsWifiBinding.bind(view))
                null
            },
            init = { }
        )
    }

    private fun showRadio(container: FrameLayout) {
        tabHost.show(
            container,
            CONNECTIONS_RADIO_CACHE_KEY,
            R.layout.tab_general_radio,
            onShow = { view ->
                generalController.bindRadio(TabGeneralRadioBinding.bind(view))
            },
            init = { }
        )
    }

    private fun showObd(container: FrameLayout) {
        tabHost.show(container, "conn_obd", R.layout.tab_connections_obd,
            onShow = { view -> obdController.bind(TabConnectionsObdBinding.bind(view)) }, init = {})
    }

    private fun resolveTab(initialTab: String): SettingsConnectionTab = when (initialTab) {
        RADIO_ROUTE_KEY -> SettingsConnectionTab.RADIO
        "obd" -> SettingsConnectionTab.OBD
        else -> SettingsConnectionTab.WIFI
    }

    private val SettingsConnectionTab.routeKey: String
        get() = when (this) {
            SettingsConnectionTab.RADIO -> RADIO_ROUTE_KEY
            SettingsConnectionTab.WIFI -> WIFI_ROUTE_KEY
            SettingsConnectionTab.OBD -> "obd"
        }

    private companion object {
        private const val WIFI_ROUTE_KEY = "wifi"
        private const val RADIO_ROUTE_KEY = "radio"
        private const val CONNECTIONS_WIFI_CACHE_KEY = "conn_wifi"
        private const val CONNECTIONS_RADIO_CACHE_KEY = "gen_radio"
    }
}

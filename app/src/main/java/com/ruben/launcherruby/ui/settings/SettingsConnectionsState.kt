package com.ruben.launcherruby.ui.settings

internal enum class SettingsConnectionTab {
    WIFI,
    RADIO
}

internal enum class SettingsConnectionsAction {
    STOP_WIFI,
    SHOW_WIFI,
    SHOW_RADIO
}

internal class SettingsConnectionsState(
    initialTab: SettingsConnectionTab = SettingsConnectionTab.WIFI
) {
    val selectedTab: SettingsConnectionTab
        get() = currentTab

    private var currentTab = initialTab
    private var visible = false
    private var paused = false

    fun select(tab: SettingsConnectionTab): List<SettingsConnectionsAction> {
        val wasVisible = visible
        val wasPaused = paused
        val previousTab = currentTab

        if (wasVisible && !wasPaused && previousTab == tab) {
            return emptyList()
        }

        val actions = mutableListOf<SettingsConnectionsAction>()
        if (wasVisible && !wasPaused && previousTab == SettingsConnectionTab.WIFI && tab != SettingsConnectionTab.WIFI) {
            actions += SettingsConnectionsAction.STOP_WIFI
        }

        currentTab = tab
        visible = true
        paused = false

        if (!wasVisible || wasPaused || previousTab != tab) {
            actions += when (tab) {
                SettingsConnectionTab.WIFI -> SettingsConnectionsAction.SHOW_WIFI
                SettingsConnectionTab.RADIO -> SettingsConnectionsAction.SHOW_RADIO
            }
        }

        return actions
    }

    fun onPause(): List<SettingsConnectionsAction> {
        if (!visible || paused) return emptyList()
        paused = true
        return if (currentTab == SettingsConnectionTab.WIFI) {
            listOf(SettingsConnectionsAction.STOP_WIFI)
        } else {
            emptyList()
        }
    }

    fun onResume(): List<SettingsConnectionsAction> {
        if (!visible || !paused) return emptyList()
        paused = false
        return if (currentTab == SettingsConnectionTab.WIFI) {
            listOf(SettingsConnectionsAction.SHOW_WIFI)
        } else {
            emptyList()
        }
    }
}

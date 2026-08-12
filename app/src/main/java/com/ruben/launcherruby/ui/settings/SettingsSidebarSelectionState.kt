package com.ruben.launcherruby.ui.settings

class SettingsSidebarSelectionState {

    private var selectedSection: SettingsSection? = null

    fun select(section: SettingsSection): Boolean {
        if (selectedSection == section) return false
        selectedSection = section
        return true
    }

    fun clear() {
        selectedSection = null
    }
}

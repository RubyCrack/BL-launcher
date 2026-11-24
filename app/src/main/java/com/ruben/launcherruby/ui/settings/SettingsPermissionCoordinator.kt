package com.ruben.launcherruby.ui.settings

internal enum class SettingsPermissionAction {
    STOP_LOGS,
    EXPORT_DIAGNOSTICS,
    CAPTURE_OEM_LOGCAT
}

internal class SettingsPermissionCoordinator {
    private var pending: SettingsPermissionAction? = null

    fun begin(action: SettingsPermissionAction): Boolean {
        if (pending != null) return false
        pending = action
        return true
    }

    fun pendingAction(): SettingsPermissionAction? = pending

    fun complete(): SettingsPermissionAction? {
        val action = pending ?: return null
        pending = null
        return action
    }

    fun restore(serialized: String?) {
        if (pending != null) return
        pending = serialized?.let { value ->
            SettingsPermissionAction.entries.firstOrNull { it.name == value }
        }
    }
}

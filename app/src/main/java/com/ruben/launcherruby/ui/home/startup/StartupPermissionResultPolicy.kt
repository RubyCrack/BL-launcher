package com.ruben.launcherruby.ui.home.startup

internal enum class StartupPermissionResult {
    GRANTED,
    DENIED,
    SKIPPED
}

internal object StartupPermissionResultPolicy {
    fun fromGrantResults(grantResults: IntArray): StartupPermissionResult =
        if (grantResults.isNotEmpty() && grantResults.all { it == 0 }) {
            StartupPermissionResult.GRANTED
        } else {
            StartupPermissionResult.DENIED
        }

    fun allowsFollowUpPrompt(result: StartupPermissionResult): Boolean =
        result == StartupPermissionResult.GRANTED
}

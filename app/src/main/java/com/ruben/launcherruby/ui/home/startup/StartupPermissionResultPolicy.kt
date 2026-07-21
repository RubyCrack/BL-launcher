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

internal class StartupPermissionFollowUpGate {
    private var audioPermissionPromptAllowed = false

    fun restoreFollowUpAllowed(allowed: Boolean) {
        audioPermissionPromptAllowed = allowed
    }

    fun onPermissionResult(result: StartupPermissionResult) {
        audioPermissionPromptAllowed = StartupPermissionResultPolicy.allowsFollowUpPrompt(result)
    }

    fun canRequestAudioPermission(): Boolean = audioPermissionPromptAllowed
}

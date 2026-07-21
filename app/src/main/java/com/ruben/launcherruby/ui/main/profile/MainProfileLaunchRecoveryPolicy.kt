package com.ruben.launcherruby.ui.main.profile

internal enum class MainProfileLaunchRecoveryAction {
    LAUNCH_EXTERNAL,
    FALLBACK_INTERNAL_HOME
}

internal object MainProfileLaunchRecoveryPolicy {
    fun resolve(launchIntentAvailable: Boolean): MainProfileLaunchRecoveryAction =
        if (launchIntentAvailable) {
            MainProfileLaunchRecoveryAction.LAUNCH_EXTERNAL
        } else {
            MainProfileLaunchRecoveryAction.FALLBACK_INTERNAL_HOME
        }
}

package com.ruben.launcherruby.ui.home.startup

internal enum class HomeStartupResumeMode {
    INITIAL,
    RESTORE_ESSENTIALS,
    RESTORE_SECONDARY,
    WARM
}

internal object HomeStartupResumePolicy {
    fun resolve(
        isSettled: Boolean,
        essentialsCompleted: Boolean,
        secondaryCompleted: Boolean
    ): HomeStartupResumeMode = when {
        HomeInitialResumePolicy.shouldApplyImmediately(isSettled) ->
            HomeStartupResumeMode.WARM
        secondaryCompleted -> HomeStartupResumeMode.RESTORE_SECONDARY
        essentialsCompleted -> HomeStartupResumeMode.RESTORE_ESSENTIALS
        else -> HomeStartupResumeMode.INITIAL
    }
}

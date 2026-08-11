package com.ruben.launcherruby.ui.home.startup

internal enum class HomeStartupResumeMode {
    INITIAL,
    RESTORE_ESSENTIALS,
    RESTORE_SECONDARY,
    WARM
}

internal data class HomePendingProfileRefreshPlan(
    val refreshPreferences: Boolean,
    val applyTheme: Boolean,
    val notifyAlbumController: Boolean
)

internal class HomePendingProfileRefreshState {
    private var pending = false

    fun markPending() {
        pending = true
    }

    fun consume(resumeMode: HomeStartupResumeMode): HomePendingProfileRefreshPlan? {
        if (!pending) return null
        pending = false
        return HomePendingProfileRefreshPlan(
            refreshPreferences = resumeMode == HomeStartupResumeMode.INITIAL,
            applyTheme = resumeMode != HomeStartupResumeMode.WARM,
            notifyAlbumController = true
        )
    }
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

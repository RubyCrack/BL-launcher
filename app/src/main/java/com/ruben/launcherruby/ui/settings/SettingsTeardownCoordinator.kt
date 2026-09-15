package com.ruben.launcherruby.ui.settings

internal class SettingsTeardownCoordinator {
    private var hasRun = false

    fun run(
        releaseTransientUi: () -> Unit,
        releaseControllers: List<() -> Unit>,
        clearTabs: () -> Unit
    ): RuntimeException? {
        if (hasRun) return null
        hasRun = true

        var firstFailure: RuntimeException? = null
        try {
            releaseTransientUi()
        } catch (failure: RuntimeException) {
            firstFailure = failure
        }
        releaseControllers.forEach { releaseController ->
            try {
                releaseController()
            } catch (failure: RuntimeException) {
                if (firstFailure == null) firstFailure = failure
            }
        }
        try {
            clearTabs()
        } catch (failure: RuntimeException) {
            if (firstFailure == null) firstFailure = failure
        }
        return firstFailure
    }
}

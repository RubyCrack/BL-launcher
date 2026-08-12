package com.ruben.launcherruby.ui.settings

internal class SettingsTeardownCoordinator {
    private var hasRun = false

    fun run(
        releaseTransientUi: () -> Unit,
        releaseControllers: () -> Unit,
        clearTabs: () -> Unit
    ) {
        if (hasRun) return
        hasRun = true
        releaseTransientUi()
        releaseControllers()
        clearTabs()
    }
}

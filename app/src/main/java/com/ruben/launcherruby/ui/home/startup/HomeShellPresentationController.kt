package com.ruben.launcherruby.ui.home.startup

class HomeShellPresentationController(
    private val refreshPreferences: () -> Unit,
    private val rebuildAccentViews: () -> Unit,
    private val applyStaticTheme: () -> Unit,
    private val applyStaticProfile: () -> Unit
) {
    fun apply() {
        refreshPreferences()
        rebuildAccentViews()
        applyStaticTheme()
        applyStaticProfile()
    }
}

package com.ruben.launcherruby.features.music

internal enum class MusicAppLaunchMode {
    MANUAL_OPEN,
    AUTO_RESUME
}

internal class MusicAppLaunchCoordinator(
    private val selectPackage: (String) -> Unit,
    private val launchPackage: (String) -> Boolean,
    private val armAutoResume: (String) -> Unit,
    private val cancelAutoResume: () -> Unit,
    private val onManualLaunch: (String) -> Unit = {}
) {
    fun launch(packageName: String, mode: MusicAppLaunchMode): Boolean {
        if (mode == MusicAppLaunchMode.MANUAL_OPEN) cancelAutoResume()
        selectPackage(packageName)
        val launched = launchPackage(packageName)
        if (launched) when (mode) {
            MusicAppLaunchMode.AUTO_RESUME -> armAutoResume(packageName)
            MusicAppLaunchMode.MANUAL_OPEN -> onManualLaunch(packageName)
        }
        return launched
    }
}

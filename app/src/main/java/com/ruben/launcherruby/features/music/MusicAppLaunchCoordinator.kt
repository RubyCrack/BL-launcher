package com.ruben.launcherruby.features.music

internal enum class MusicAppLaunchMode {
    MANUAL_OPEN,
    AUTO_RESUME
}

internal class MusicAppLaunchCoordinator(
    private val selectPackage: (String) -> Unit,
    private val launchPackage: (String) -> Boolean,
    private val armAutoResume: (String) -> Unit,
    private val cancelAutoResume: (String) -> Unit
) {
    fun launch(packageName: String, mode: MusicAppLaunchMode): Boolean {
        selectPackage(packageName)
        if (mode == MusicAppLaunchMode.MANUAL_OPEN) {
            cancelAutoResume(packageName)
        }
        val launched = launchPackage(packageName)
        if (launched && mode == MusicAppLaunchMode.AUTO_RESUME) {
            armAutoResume(packageName)
        }
        return launched
    }
}

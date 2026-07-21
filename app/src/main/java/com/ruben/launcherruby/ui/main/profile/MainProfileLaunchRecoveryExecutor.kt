package com.ruben.launcherruby.ui.main.profile

internal class MainProfileLaunchRecoveryExecutor(
    private val persistInternalPackage: (String) -> Unit,
    private val showMissingPackageWarning: (String) -> Unit,
    private val launchInternalHome: () -> Unit
) {
    fun recover(preferenceKey: String, missingPackage: String) {
        persistInternalPackage(preferenceKey)
        showMissingPackageWarning(missingPackage)
        launchInternalHome()
    }
}

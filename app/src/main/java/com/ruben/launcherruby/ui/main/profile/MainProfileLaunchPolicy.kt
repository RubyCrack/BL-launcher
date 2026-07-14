package com.ruben.launcherruby.ui.main.profile

import com.ruben.launcherruby.core.prefs.Prefs

internal sealed interface MainProfileLaunchTarget {
    data object InternalHome : MainProfileLaunchTarget
    data class ExternalApp(val packageName: String) : MainProfileLaunchTarget
}

internal object MainProfileLaunchPolicy {
    fun packagePreferenceKey(profile: String): String =
        if (profile == "PAPA") Prefs.Key.PKG_PAPA else Prefs.Key.PKG_RUBEN

    fun resolveTarget(
        configuredPackage: String?,
        launcherPackage: String
    ): MainProfileLaunchTarget =
        if (configuredPackage.isNullOrEmpty() || configuredPackage == launcherPackage) {
            MainProfileLaunchTarget.InternalHome
        } else {
            MainProfileLaunchTarget.ExternalApp(configuredPackage)
        }
}

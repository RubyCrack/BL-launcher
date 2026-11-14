package com.ruben.launcherruby.ui.main.profile

import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager

internal sealed interface MainProfileLaunchTarget {
    data object InternalHome : MainProfileLaunchTarget
    data class ExternalApp(val packageName: String) : MainProfileLaunchTarget
}

internal object MainProfileLaunchPolicy {
    fun isSupportedProfile(profile: String): Boolean = profile in ProfilePrefsManager.PROFILES

    fun packagePreferenceKey(profile: String): String =
        if (profile == ProfilePrefsManager.PROFILE_PAPA) Prefs.Key.PKG_PAPA else Prefs.Key.PKG_RUBEN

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

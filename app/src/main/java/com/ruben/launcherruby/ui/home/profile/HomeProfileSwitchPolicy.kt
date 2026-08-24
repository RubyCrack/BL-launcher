package com.ruben.launcherruby.ui.home.profile

import com.ruben.launcherruby.core.prefs.ProfilePrefsManager

internal object HomeProfileSwitchPolicy {

    fun nextProfile(currentProfile: String?): String =
        if (currentProfile == ProfilePrefsManager.PROFILE_PAPA) {
            ProfilePrefsManager.PROFILE_RUBEN
        } else {
            ProfilePrefsManager.PROFILE_PAPA
        }

    fun photoPathForProfile(
        profile: String,
        papaPhotoPath: String?,
        rubenPhotoPath: String?
    ): String? = when (profile) {
        ProfilePrefsManager.PROFILE_PAPA -> papaPhotoPath?.takeIf { it.isNotBlank() }
        ProfilePrefsManager.PROFILE_RUBEN -> rubenPhotoPath?.takeIf { it.isNotBlank() }
        else -> null
    }

    fun profileName(
        profile: String,
        papaName: String?,
        rubenName: String?,
        defaultPapaName: String,
        defaultRubenName: String
    ): String = when (profile) {
        ProfilePrefsManager.PROFILE_PAPA -> papaName?.takeIf { it.isNotBlank() } ?: defaultPapaName
        ProfilePrefsManager.PROFILE_RUBEN -> rubenName?.takeIf { it.isNotBlank() } ?: defaultRubenName
        else -> defaultRubenName
    }
}

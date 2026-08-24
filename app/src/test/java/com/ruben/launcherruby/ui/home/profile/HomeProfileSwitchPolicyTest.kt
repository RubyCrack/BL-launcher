package com.ruben.launcherruby.ui.home.profile

import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeProfileSwitchPolicyTest {

    @Test
    fun nextProfileTogglesBetweenPapaAndRuben() {
        assertEquals(
            ProfilePrefsManager.PROFILE_RUBEN,
            HomeProfileSwitchPolicy.nextProfile(ProfilePrefsManager.PROFILE_PAPA)
        )
        assertEquals(
            ProfilePrefsManager.PROFILE_PAPA,
            HomeProfileSwitchPolicy.nextProfile(ProfilePrefsManager.PROFILE_RUBEN)
        )
        assertEquals(
            ProfilePrefsManager.PROFILE_PAPA,
            HomeProfileSwitchPolicy.nextProfile(null)
        )
    }

    @Test
    fun photoPathSelectsExpectedProfilePath() {
        val papaPath = "/data/user/0/com.ruben.launcherruby/files/papa.jpg"
        val rubenPath = "/data/user/0/com.ruben.launcherruby/files/ruben.jpg"

        assertEquals(
            papaPath,
            HomeProfileSwitchPolicy.photoPathForProfile(
                ProfilePrefsManager.PROFILE_PAPA,
                papaPhotoPath = papaPath,
                rubenPhotoPath = rubenPath
            )
        )

        assertEquals(
            rubenPath,
            HomeProfileSwitchPolicy.photoPathForProfile(
                ProfilePrefsManager.PROFILE_RUBEN,
                papaPhotoPath = papaPath,
                rubenPhotoPath = rubenPath
            )
        )

        assertNull(
            HomeProfileSwitchPolicy.photoPathForProfile(
                ProfilePrefsManager.PROFILE_PAPA,
                papaPhotoPath = "",
                rubenPhotoPath = rubenPath
            )
        )
    }

    @Test
    fun profileNameReturnsCustomOrFallbackName() {
        assertEquals(
            "Papa Juan",
            HomeProfileSwitchPolicy.profileName(
                ProfilePrefsManager.PROFILE_PAPA,
                papaName = "Papa Juan",
                rubenName = "Rubén",
                defaultPapaName = "PERFIL 1",
                defaultRubenName = "PERFIL 2"
            )
        )

        assertEquals(
            "PERFIL 1",
            HomeProfileSwitchPolicy.profileName(
                ProfilePrefsManager.PROFILE_PAPA,
                papaName = null,
                rubenName = "Rubén",
                defaultPapaName = "PERFIL 1",
                defaultRubenName = "PERFIL 2"
            )
        )

        assertEquals(
            "Rubén G.",
            HomeProfileSwitchPolicy.profileName(
                ProfilePrefsManager.PROFILE_RUBEN,
                papaName = "Papa Juan",
                rubenName = "Rubén G.",
                defaultPapaName = "PERFIL 1",
                defaultRubenName = "PERFIL 2"
            )
        )
    }
}

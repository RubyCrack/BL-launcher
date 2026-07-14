package com.ruben.launcherruby.ui.main.profile

import com.ruben.launcherruby.core.prefs.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test

class MainProfileLaunchPolicyTest {
    @Test
    fun papaUsesPapaPackagePreference() {
        assertEquals(Prefs.Key.PKG_PAPA, MainProfileLaunchPolicy.packagePreferenceKey("PAPA"))
    }

    @Test
    fun rubenUsesRubenPackagePreference() {
        assertEquals(Prefs.Key.PKG_RUBEN, MainProfileLaunchPolicy.packagePreferenceKey("RUBEN"))
    }

    @Test
    fun emptyPackageUsesInternalHome() {
        assertEquals(
            MainProfileLaunchTarget.InternalHome,
            MainProfileLaunchPolicy.resolveTarget("", "com.blackbird")
        )
    }

    @Test
    fun ownPackageUsesInternalHome() {
        assertEquals(
            MainProfileLaunchTarget.InternalHome,
            MainProfileLaunchPolicy.resolveTarget("com.blackbird", "com.blackbird")
        )
    }

    @Test
    fun configuredPackageUsesExternalApp() {
        assertEquals(
            MainProfileLaunchTarget.ExternalApp("com.spotify.music"),
            MainProfileLaunchPolicy.resolveTarget("com.spotify.music", "com.blackbird")
        )
    }
}

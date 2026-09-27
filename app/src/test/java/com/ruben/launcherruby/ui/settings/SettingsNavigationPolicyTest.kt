package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsNavigationPolicyTest {

    @Test
    fun defaultRouteIsAppearanceHome() {
        assertEquals(
            SettingsRoute(SettingsSection.APPEARANCE, "home"),
            SettingsNavigationPolicy.DEFAULT
        )
    }

    @Test
    fun canonicalRoutesKeepValidTabsAndRejectUnknownTabs() {
        assertEquals(
            SettingsRoute(SettingsSection.FUNCTIONS, "music"),
            SettingsNavigationPolicy.restore("functions", "music")
        )
        assertEquals(
            SettingsRoute(SettingsSection.FUNCTIONS, "apps"),
            SettingsNavigationPolicy.restore("functions", "unknown")
        )
        assertEquals(
            SettingsRoute(SettingsSection.ADVANCED, "tweaks"),
            SettingsNavigationPolicy.restore("advanced", "tweaks")
        )
    }

    @Test
    fun graphicsMusicTabIsRestoredUnderAppearance() {
        assertEquals(
            SettingsRoute(SettingsSection.APPEARANCE, "music"),
            SettingsNavigationPolicy.restore("appearance", "music")
        )
    }

    @Test
    fun legacyDisplayRoutesMoveToTheirFunctionalOwners() {
        assertEquals(
            SettingsRoute(SettingsSection.FUNCTIONS, "location"),
            SettingsNavigationPolicy.restore("display", "gps")
        )
        assertEquals(
            SettingsRoute(SettingsSection.FUNCTIONS, "driving"),
            SettingsNavigationPolicy.restore("display", "unit")
        )
        assertEquals(
            SettingsRoute(SettingsSection.APPEARANCE, "lighting"),
            SettingsNavigationPolicy.restore("display", "led")
        )
    }

    @Test
    fun legacyGeneralRoutesMoveHealthAndRadioOutOfSystem() {
        assertEquals(
            SettingsRoute(SettingsSection.ADVANCED, "status"),
            SettingsNavigationPolicy.restore("general", "health")
        )
        assertEquals(
            SettingsRoute(SettingsSection.CONNECTIONS, "radio"),
            SettingsNavigationPolicy.restore("general", "radio")
        )
    }

    @Test
    fun unknownRouteFallsBackSafely() {
        assertEquals(SettingsNavigationPolicy.DEFAULT, SettingsNavigationPolicy.restore("x", "y"))
    }
}

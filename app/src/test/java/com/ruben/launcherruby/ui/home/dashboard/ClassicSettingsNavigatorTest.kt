package com.ruben.launcherruby.ui.home.dashboard

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicSettingsNavigatorTest {
    @Test
    fun successfulSpecificDestinationDoesNotOpenFallback() {
        val attempts = mutableListOf<String>()
        val navigator = ClassicSettingsNavigator { action ->
            attempts += action
            true
        }

        assertTrue(navigator.open(ClassicSettingsDestination.BLUETOOTH))
        assertEquals(listOf(Settings.ACTION_BLUETOOTH_SETTINGS), attempts)
    }

    @Test
    fun unavailableSpecificDestinationFallsBackToGeneralSettings() {
        val attempts = mutableListOf<String>()
        val navigator = ClassicSettingsNavigator { action ->
            attempts += action
            action == Settings.ACTION_SETTINGS
        }

        assertTrue(navigator.open(ClassicSettingsDestination.WIFI))
        assertEquals(listOf(Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_SETTINGS), attempts)
    }

    @Test
    fun totalFailureReturnsFalseWithoutRetryingForever() {
        val attempts = mutableListOf<String>()
        val navigator = ClassicSettingsNavigator { action ->
            attempts += action
            false
        }

        assertFalse(navigator.open(ClassicSettingsDestination.LOCATION))
        assertEquals(listOf(Settings.ACTION_LOCATION_SOURCE_SETTINGS, Settings.ACTION_SETTINGS), attempts)
    }

    @Test
    fun destinationsUsePlatformSettingsActions() {
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, ClassicSettingsDestination.BLUETOOTH.action)
        assertEquals(Settings.ACTION_WIFI_SETTINGS, ClassicSettingsDestination.WIFI.action)
        assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, ClassicSettingsDestination.LOCATION.action)
    }

    @Test
    fun platformSettingsPackageWinsOverOtherHandlers() {
        val selected = ClassicSettingsHandlerResolver.select(
            listOf(
                ClassicSettingsHandler("com.vendor.panel", "VendorActivity", isSystem = true),
                ClassicSettingsHandler("com.android.settings", "SettingsActivity", isSystem = true)
            )
        )

        assertEquals("com.android.settings", selected?.packageName)
    }

    @Test
    fun oemSystemHandlerIsUsedWhenPlatformSettingsIsAbsent() {
        val selected = ClassicSettingsHandlerResolver.select(
            listOf(
                ClassicSettingsHandler("com.example.browser", "BrowserActivity", isSystem = false),
                ClassicSettingsHandler("com.oem.settings", "OemSettingsActivity", isSystem = true)
            )
        )

        assertEquals("com.oem.settings", selected?.packageName)
    }

    @Test
    fun androidResolverIsSkippedInFavorOfRealSystemSettings() {
        val selected = ClassicSettingsHandlerResolver.select(
            listOf(
                ClassicSettingsHandler(
                    "android",
                    "com.android.internal.app.ResolverActivity",
                    isSystem = true
                ),
                ClassicSettingsHandler(
                    "com.android.tv.settings",
                    "BluetoothActivity",
                    isSystem = true
                )
            )
        )

        assertEquals("com.android.tv.settings", selected?.packageName)
    }
}

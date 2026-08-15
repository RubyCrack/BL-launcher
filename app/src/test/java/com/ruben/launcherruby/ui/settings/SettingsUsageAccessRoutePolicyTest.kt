package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsUsageAccessRoutePolicyTest {

    @Test
    fun prefersUsageAccessThenAppDetailsThenSystemSettings() {
        assertEquals(
            SettingsUsageAccessRoute.USAGE_ACCESS,
            SettingsUsageAccessRoutePolicy.select(usageAccessAvailable = true, appDetailsAvailable = true)
        )
        assertEquals(
            SettingsUsageAccessRoute.APP_DETAILS,
            SettingsUsageAccessRoutePolicy.select(usageAccessAvailable = false, appDetailsAvailable = true)
        )
        assertEquals(
            SettingsUsageAccessRoute.SYSTEM_SETTINGS,
            SettingsUsageAccessRoutePolicy.select(usageAccessAvailable = false, appDetailsAvailable = false)
        )
    }

    @Test
    fun launcherFallsBackWhenAnOemRouteThrows() {
        val attempted = mutableListOf<SettingsUsageAccessRoute>()
        val launched = SettingsUsageAccessRoutePolicy.launch(
            routes = listOf(
                SettingsUsageAccessRoute.USAGE_ACCESS,
                SettingsUsageAccessRoute.APP_DETAILS,
                SettingsUsageAccessRoute.SYSTEM_SETTINGS
            )
        ) { route ->
            attempted += route
            if (route == SettingsUsageAccessRoute.USAGE_ACCESS) error("OEM route failure")
        }

        assertEquals(SettingsUsageAccessRoute.APP_DETAILS, launched)
        assertEquals(
            listOf(SettingsUsageAccessRoute.USAGE_ACCESS, SettingsUsageAccessRoute.APP_DETAILS),
            attempted
        )
    }
}

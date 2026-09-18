package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationNotificationRouterTest {

    @Test
    fun recognizesOnlyProvidersWithDedicatedParsers() {
        assertEquals(true, NavigationNotificationRouter.isSupportedPackage("com.google.android.apps.maps"))
        assertEquals(true, NavigationNotificationRouter.isSupportedPackage("com.waze"))
        assertEquals(false, NavigationNotificationRouter.isSupportedPackage("com.example.navigation"))
    }

    @Test
    fun routesGoogleMapsToTheTypedParser() {
        val result = NavigationNotificationRouter.parseResult(
            NavigationNotificationPayload(
                key = "maps",
                packageName = "com.google.android.apps.maps",
                isOngoing = true,
                title = "200 m",
                text = "Gira a la izquierda en Avenida del Sol",
                sub = null,
                big = null
            )
        )

        require(result is NavigationParseResult.Success)
        assertEquals(NavigationState.Maneuver.TURN_LEFT, result.state.maneuver)
    }

    @Test
    fun routesWazeOnlyThroughItsDedicatedAdapter() {
        val result = NavigationNotificationRouter.parseResult(
            NavigationNotificationPayload(
                key = "waze",
                packageName = "com.waze",
                isOngoing = true,
                title = "Waze",
                text = "Gira a la derecha dentro de 400 m",
                sub = null,
                big = null
            )
        )

        require(result is NavigationParseResult.Success)
        assertEquals(NavigationState.Maneuver.TURN_RIGHT, result.state.maneuver)
    }

    @Test
    fun ignoresOngoingNotificationsFromUnsupportedConfiguredProviders() {
        val result = NavigationNotificationRouter.parseResult(
            NavigationNotificationPayload(
                key = "unsupported",
                packageName = "com.example.navigation",
                isOngoing = true,
                title = "250 m",
                text = "Turn left onto Main Street",
                sub = null,
                big = null
            )
        )

        assertEquals(NavigationParseResult.NotNavigation, result)
    }

    @Test
    fun ignoresNonOngoingWazeNotifications() {
        val result = NavigationNotificationRouter.parseResult(
            NavigationNotificationPayload(
                key = "waze-not-ongoing",
                packageName = "com.waze",
                isOngoing = false,
                title = "Waze",
                text = "Gira a la derecha dentro de 400 m",
                sub = null,
                big = null
            )
        )

        assertEquals(NavigationParseResult.NotNavigation, result)
    }
}

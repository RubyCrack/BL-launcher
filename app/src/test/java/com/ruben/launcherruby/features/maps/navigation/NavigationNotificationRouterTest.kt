package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class NavigationNotificationRouterTest {

    @Test
    fun routesGoogleMapsToTheExistingAdapter() {
        val state = NavigationNotificationRouter.parse(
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

        assertNotNull(state)
        assertEquals(NavigationState.Maneuver.TURN_LEFT, state?.maneuver)
    }

    @Test
    fun routesWazeOnlyThroughItsDedicatedAdapter() {
        val state = NavigationNotificationRouter.parse(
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

        assertNotNull(state)
        assertEquals(NavigationState.Maneuver.TURN_RIGHT, state?.maneuver)
    }

    @Test
    fun ignoresOngoingNotificationsFromUnsupportedConfiguredProviders() {
        val state = NavigationNotificationRouter.parse(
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

        assertEquals(null, state)
    }
}

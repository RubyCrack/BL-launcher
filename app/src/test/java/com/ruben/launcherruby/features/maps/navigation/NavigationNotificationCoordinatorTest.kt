package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NavigationNotificationCoordinatorTest {

    @Test
    fun invalidUpdateClearsOnlyWhenItsKeyOwnsThePublishedNavigation() {
        val coordinator = NavigationNotificationCoordinator()

        val published = coordinator.onNotificationUpdated(
            payload(key = "owner", ongoing = true)
        )
        val ignored = coordinator.onNotificationUpdated(
            payload(key = "other", ongoing = false)
        )
        val cleared = coordinator.onNotificationUpdated(
            payload(key = "owner", ongoing = false)
        )
        val alreadyReleased = coordinator.onNotificationUpdated(
            payload(key = "owner", ongoing = false)
        )

        assertEquals(
            NavigationState.Maneuver.TURN_RIGHT,
            (published as NavigationNotificationUpdate.Publish).state.maneuver
        )
        assertSame(NavigationNotificationUpdate.Ignore, ignored)
        assertSame(NavigationNotificationUpdate.Clear, cleared)
        assertSame(NavigationNotificationUpdate.Ignore, alreadyReleased)
    }

    private fun payload(key: String, ongoing: Boolean) = NavigationNotificationPayload(
        key = key,
        packageName = NavigationNotificationRouter.WAZE_PACKAGE,
        isOngoing = ongoing,
        title = "Waze",
        text = "Gira a la derecha dentro de 300 m",
        sub = null,
        big = null
    )
}

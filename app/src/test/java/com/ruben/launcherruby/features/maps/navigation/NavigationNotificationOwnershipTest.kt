package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationNotificationOwnershipTest {

    @Test
    fun removalOnlyClearsTheNotificationThatOwnsNavigationState() {
        val ownership = NavigationNotificationOwnership()
        ownership.claim("maps")
        ownership.claim("waze")

        assertFalse(ownership.releaseIfOwned("maps"))
        assertTrue(ownership.releaseIfOwned("waze"))
    }
}

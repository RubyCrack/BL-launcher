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

    @Test
    fun removingMostRecentlyUpdatedOwnerPromotesPreviousValidCandidate() {
        val coordinator = NavigationNotificationCoordinator()

        coordinator.onNotificationUpdated(mapsPayload(key = "maps"))
        coordinator.onNotificationUpdated(wazePayload(key = "waze"))

        val promoted = coordinator.onNotificationRemoved("waze")

        assertEquals(
            NavigationState.Maneuver.TURN_LEFT,
            (promoted as NavigationNotificationUpdate.Publish).state.maneuver
        )
    }

    @Test
    fun invalidOwnerUpdatePromotesPreviousValidCandidate() {
        val coordinator = NavigationNotificationCoordinator()

        coordinator.onNotificationUpdated(mapsPayload(key = "maps"))
        coordinator.onNotificationUpdated(wazePayload(key = "waze"))

        val promoted = coordinator.onNotificationUpdated(
            wazePayload(key = "waze", ongoing = false)
        )

        assertEquals(
            NavigationState.Maneuver.TURN_LEFT,
            (promoted as NavigationNotificationUpdate.Publish).state.maneuver
        )
    }

    @Test
    fun latestRuntimeUpdateOwnsNavigationRegardlessOfProviderPriority() {
        val coordinator = NavigationNotificationCoordinator()

        coordinator.onNotificationUpdated(wazePayload(key = "waze"))
        val latest = coordinator.onNotificationUpdated(mapsPayload(key = "maps"))

        assertEquals(
            NavigationState.Maneuver.TURN_LEFT,
            (latest as NavigationNotificationUpdate.Publish).state.maneuver
        )
        assertSame(NavigationNotificationUpdate.Ignore, coordinator.onNotificationRemoved("waze"))
    }

    @Test
    fun coldStartSelectsWazeBeforeMapsIndependentlyOfFrameworkOrder() {
        val maps = mapsPayload(key = "maps", postedAtMillis = 2_000L)
        val waze = wazePayload(key = "waze", postedAtMillis = 1_000L)

        val forward = NavigationNotificationCoordinator()
            .onNotificationsInitialized(listOf(maps, waze))
        val reversed = NavigationNotificationCoordinator()
            .onNotificationsInitialized(listOf(waze, maps))

        assertEquals(
            NavigationState.Maneuver.TURN_RIGHT,
            (forward as NavigationNotificationUpdate.Publish).state.maneuver
        )
        assertEquals(
            NavigationState.Maneuver.TURN_RIGHT,
            (reversed as NavigationNotificationUpdate.Publish).state.maneuver
        )
    }

    @Test
    fun coldStartRemovalPromotesNextCandidateAndClearsOnlyAfterLastCandidate() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationsInitialized(
            listOf(mapsPayload(key = "maps"), wazePayload(key = "waze"))
        )

        val promoted = coordinator.onNotificationRemoved("waze")
        val cleared = coordinator.onNotificationRemoved("maps")

        assertEquals(
            NavigationState.Maneuver.TURN_LEFT,
            (promoted as NavigationNotificationUpdate.Publish).state.maneuver
        )
        assertSame(NavigationNotificationUpdate.Clear, cleared)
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

    private fun mapsPayload(
        key: String,
        ongoing: Boolean = true,
        postedAtMillis: Long = 0L
    ) = NavigationNotificationPayload(
        key = key,
        packageName = NavigationNotificationRouter.MAPS_PACKAGE,
        isOngoing = ongoing,
        title = "200 m",
        text = "Gira a la izquierda en Avenida del Sol",
        sub = null,
        big = null,
        postedAtMillis = postedAtMillis
    )

    private fun wazePayload(
        key: String,
        ongoing: Boolean = true,
        postedAtMillis: Long = 0L
    ) = NavigationNotificationPayload(
        key = key,
        packageName = NavigationNotificationRouter.WAZE_PACKAGE,
        isOngoing = ongoing,
        title = "Waze",
        text = "Gira a la derecha dentro de 300 m",
        sub = null,
        big = null,
        postedAtMillis = postedAtMillis
    )
}

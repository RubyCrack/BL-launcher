package com.ruben.launcherruby.features.maps.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationNotificationCoordinatorTest {

    @Test
    fun updatingAnExistingKeyMakesItTheNewestFallbackForRemovalAndMalformedOwner() {
        for (malformedOwner in listOf(false, true)) {
            val coordinator = NavigationNotificationCoordinator()
            coordinator.onNotificationUpdated(mapsPayload(key = "old-key"), nowMs = 100L)
            coordinator.onNotificationUpdated(wazePayload(key = "other-key"), nowMs = 200L)
            coordinator.onNotificationUpdated(mapsPayload(key = "old-key"), nowMs = 300L)
            coordinator.onNotificationUpdated(mapsPayload(key = "owner"), nowMs = 400L)

            val promoted = if (malformedOwner) {
                coordinator.onNotificationUpdated(malformedMapsPayload(key = "owner"), nowMs = 500L)
            } else {
                coordinator.onNotificationRemoved("owner")
            }

            assertPublishedManeuver(promoted, NavigationState.Maneuver.TURN_LEFT)
            assertTrue(promoted.cancelExpiry)
            assertSame(NavigationNotificationUpdate.Ignore, coordinator.onNotificationRemoved("other-key").update)
            assertSame(NavigationNotificationUpdate.Clear, coordinator.onNotificationRemoved("old-key").update)
        }
    }

    @Test
    fun removingNonOwnerKeepsNavigationUntilOwnerIsRemoved() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(mapsPayload(key = "maps"), nowMs = 100L)
        coordinator.onNotificationUpdated(wazePayload(key = "waze"), nowMs = 200L)

        val nonOwnerRemoved = coordinator.onNotificationRemoved("maps")
        val ownerRemoved = coordinator.onNotificationRemoved("waze")

        assertSame(NavigationNotificationUpdate.Ignore, nonOwnerRemoved.update)
        assertFalse(nonOwnerRemoved.cancelExpiry)
        assertSame(NavigationNotificationUpdate.Clear, ownerRemoved.update)
        assertTrue(ownerRemoved.cancelExpiry)
    }

    @Test
    fun malformedOwnerPromotesNewestRemainingValidCandidateImmediately() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(mapsPayload(key = "maps"), nowMs = 100L)
        coordinator.onNotificationUpdated(wazePayload(key = "waze"), nowMs = 200L)

        val decision = coordinator.onNotificationUpdated(
            malformedWazePayload(key = "waze"),
            nowMs = 300L
        )

        assertPublishedManeuver(decision, NavigationState.Maneuver.TURN_LEFT)
        assertNull(decision.expiresAtMs)
        assertTrue(decision.cancelExpiry)
        assertMalformedMetadata(decision, NavigationNotificationProvider.WAZE)
    }

    @Test
    fun malformedOwnerWithoutFallbackRetainsStateUntilOneAbsoluteDeadline() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(wazePayload(key = "owner"), nowMs = 50L)

        val decision = coordinator.onNotificationUpdated(
            malformedWazePayload(key = "owner"),
            nowMs = 1_000L
        )

        assertSame(NavigationNotificationUpdate.Ignore, decision.update)
        assertEquals(16_000L, decision.expiresAtMs)
        assertFalse(decision.cancelExpiry)
        assertMalformedMetadata(decision, NavigationNotificationProvider.WAZE)
    }

    @Test
    fun repeatedMalformedOwnerUpdatesNeverExtendFirstDeadline() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(wazePayload(key = "owner"), nowMs = 0L)

        val first = coordinator.onNotificationUpdated(
            malformedWazePayload(key = "owner"),
            nowMs = 1_000L
        )
        val repeated = coordinator.onNotificationUpdated(
            malformedWazePayload(key = "owner"),
            nowMs = 12_000L
        )

        assertEquals(16_000L, first.expiresAtMs)
        assertEquals(16_000L, repeated.expiresAtMs)
        assertFalse(repeated.cancelExpiry)
    }

    @Test
    fun graceDoesNotClearAtFourteenThousandNineHundredNinetyNineMilliseconds() {
        val coordinator = coordinatorInGrace(deadlineStartMs = 0L)

        val decision = coordinator.onGraceExpired(nowMs = 14_999L)

        assertSame(NavigationNotificationUpdate.Ignore, decision.update)
        assertEquals(15_000L, decision.expiresAtMs)
        assertFalse(decision.cancelExpiry)
    }

    @Test
    fun graceClearsAtExactlyFifteenThousandMilliseconds() {
        val coordinator = coordinatorInGrace(deadlineStartMs = 0L)

        val decision = coordinator.onGraceExpired(nowMs = 15_000L)

        assertSame(NavigationNotificationUpdate.Clear, decision.update)
        assertNull(decision.expiresAtMs)
        assertTrue(decision.cancelExpiry)
    }

    @Test
    fun malformedRepeatAtDeadlineClearsWithoutWaitingForCallback() {
        val coordinator = coordinatorInGrace(deadlineStartMs = 0L)

        val decision = coordinator.onNotificationUpdated(
            malformedWazePayload(key = "owner"),
            nowMs = 15_000L
        )

        assertSame(NavigationNotificationUpdate.Clear, decision.update)
        assertNull(decision.expiresAtMs)
        assertTrue(decision.cancelExpiry)
        assertMalformedMetadata(decision, NavigationNotificationProvider.WAZE)
    }

    @Test
    fun validRecoveryBeforeDeadlinePublishesAndCancelsGrace() {
        val coordinator = coordinatorInGrace(deadlineStartMs = 1_000L)

        val recovered = coordinator.onNotificationUpdated(
            wazePayload(key = "owner"),
            nowMs = 15_999L
        )

        assertPublishedManeuver(recovered, NavigationState.Maneuver.TURN_RIGHT)
        assertNull(recovered.expiresAtMs)
        assertTrue(recovered.cancelExpiry)
        assertSame(
            NavigationNotificationUpdate.Ignore,
            coordinator.onGraceExpired(nowMs = 16_000L).update
        )
    }

    @Test
    fun malformedNonOwnerRemovesItsCandidateWithoutDisturbingOwner() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(mapsPayload(key = "maps"), nowMs = 100L)
        coordinator.onNotificationUpdated(wazePayload(key = "waze"), nowMs = 200L)

        val malformed = coordinator.onNotificationUpdated(
            malformedMapsPayload(key = "maps"),
            nowMs = 300L
        )
        val ownerRemoved = coordinator.onNotificationRemoved("waze")

        assertSame(NavigationNotificationUpdate.Ignore, malformed.update)
        assertFalse(malformed.cancelExpiry)
        assertMalformedMetadata(malformed, NavigationNotificationProvider.MAPS)
        assertSame(NavigationNotificationUpdate.Clear, ownerRemoved.update)
    }

    @Test
    fun notNavigationRemovesOnlyItsCandidateAndOnlyOwnerRemovalPublishes() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(mapsPayload(key = "maps"), nowMs = 100L)
        coordinator.onNotificationUpdated(wazePayload(key = "waze"), nowMs = 200L)

        val nonOwner = coordinator.onNotificationUpdated(
            mapsPayload(key = "maps", ongoing = false),
            nowMs = 300L
        )
        val owner = coordinator.onNotificationUpdated(
            wazePayload(key = "waze", ongoing = false),
            nowMs = 400L
        )

        assertSame(NavigationNotificationUpdate.Ignore, nonOwner.update)
        assertSame(NavigationNotificationUpdate.Clear, owner.update)
        assertTrue(owner.cancelExpiry)
    }

    @Test
    fun unrelatedAlertNeverStealsOwnershipFromValidCandidate() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(mapsPayload(key = "maps"), nowMs = 100L)

        val alert = coordinator.onNotificationUpdated(
            wazeAlertPayload(key = "waze-alert"),
            nowMs = 200L
        )
        val ownerRemoved = coordinator.onNotificationRemoved("maps")

        assertSame(NavigationNotificationUpdate.Ignore, alert.update)
        assertNull(alert.expiresAtMs)
        assertFalse(alert.cancelExpiry)
        assertSame(NavigationNotificationUpdate.Clear, ownerRemoved.update)
    }

    @Test
    fun unrelatedOwnerAlertClearsWithoutStartingMalformedGrace() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(wazePayload(key = "owner"), nowMs = 100L)

        val alert = coordinator.onNotificationUpdated(
            wazeAlertPayload(key = "owner"),
            nowMs = 200L
        )

        assertSame(NavigationNotificationUpdate.Clear, alert.update)
        assertNull(alert.expiresAtMs)
        assertTrue(alert.cancelExpiry)
        assertSame(
            NavigationNotificationUpdate.Ignore,
            coordinator.onGraceExpired(nowMs = 15_200L).update
        )
    }

    @Test
    fun removingOwnerDuringGraceClearsImmediatelyAndCancelsExpiry() {
        val coordinator = coordinatorInGrace(deadlineStartMs = 1_000L)

        val removed = coordinator.onNotificationRemoved("owner")

        assertSame(NavigationNotificationUpdate.Clear, removed.update)
        assertNull(removed.expiresAtMs)
        assertTrue(removed.cancelExpiry)
    }

    @Test
    fun removingRuntimeOwnerPromotesNewestRemainingValidCandidate() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(mapsPayload(key = "maps-old"), nowMs = 100L)
        coordinator.onNotificationUpdated(mapsPayload(key = "maps-new"), nowMs = 200L)
        coordinator.onNotificationUpdated(wazePayload(key = "waze"), nowMs = 300L)

        val promoted = coordinator.onNotificationRemoved("waze")

        assertPublishedManeuver(promoted, NavigationState.Maneuver.TURN_LEFT)
        assertTrue(promoted.cancelExpiry)
        assertSame(
            NavigationNotificationUpdate.Ignore,
            coordinator.onNotificationRemoved("maps-old").update
        )
    }

    @Test
    fun latestRuntimeValidUpdateOwnsNavigationRegardlessOfProviderPriority() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(wazePayload(key = "waze"), nowMs = 100L)

        val latest = coordinator.onNotificationUpdated(
            mapsPayload(key = "maps"),
            nowMs = 200L
        )

        assertPublishedManeuver(latest, NavigationState.Maneuver.TURN_LEFT)
        assertSame(
            NavigationNotificationUpdate.Ignore,
            coordinator.onNotificationRemoved("waze").update
        )
    }

    @Test
    fun coldStartSelectsWazeBeforeMapsIndependentlyOfFrameworkOrder() {
        val maps = mapsPayload(key = "maps", postedAtMillis = 2_000L)
        val waze = wazePayload(key = "waze", postedAtMillis = 1_000L)

        val forward = NavigationNotificationCoordinator()
            .onNotificationsInitialized(listOf(maps, waze))
        val reversed = NavigationNotificationCoordinator()
            .onNotificationsInitialized(listOf(waze, maps))

        assertPublishedManeuver(forward, NavigationState.Maneuver.TURN_RIGHT)
        assertPublishedManeuver(reversed, NavigationState.Maneuver.TURN_RIGHT)
    }

    @Test
    fun clearResetsCandidatesOwnershipAndPendingGrace() {
        val coordinator = NavigationNotificationCoordinator()
        coordinator.onNotificationUpdated(mapsPayload(key = "maps"), nowMs = 100L)
        coordinator.onNotificationUpdated(wazePayload(key = "owner"), nowMs = 200L)
        coordinator.onNotificationUpdated(
            malformedWazePayload(key = "owner"),
            nowMs = 1_000L
        )

        coordinator.clear()

        assertSame(
            NavigationNotificationUpdate.Ignore,
            coordinator.onGraceExpired(nowMs = 16_000L).update
        )
        assertSame(
            NavigationNotificationUpdate.Ignore,
            coordinator.onNotificationRemoved("maps").update
        )
        assertSame(
            NavigationNotificationUpdate.Ignore,
            coordinator.onNotificationRemoved("owner").update
        )
    }

    private fun coordinatorInGrace(deadlineStartMs: Long): NavigationNotificationCoordinator =
        NavigationNotificationCoordinator().also { coordinator ->
            coordinator.onNotificationUpdated(
                wazePayload(key = "owner"),
                nowMs = deadlineStartMs
            )
            coordinator.onNotificationUpdated(
                malformedWazePayload(key = "owner"),
                nowMs = deadlineStartMs
            )
        }

    private fun assertPublishedManeuver(
        decision: NavigationCoordinatorDecision,
        maneuver: NavigationState.Maneuver
    ) {
        assertEquals(
            maneuver,
            (decision.update as NavigationNotificationUpdate.Publish).state.maneuver
        )
    }

    private fun assertMalformedMetadata(
        decision: NavigationCoordinatorDecision,
        provider: NavigationNotificationProvider
    ) {
        val metadata = requireNotNull(decision.malformedMetadata)
        assertEquals(provider, metadata.provider)
        assertEquals(
            NavigationParseResult.Malformed.Reason.MISSING_DISTANCE,
            metadata.reason
        )
        assertTrue(metadata.fieldShape.textPresent)
        assertTrue(metadata.fieldShape.textLength > 0)
    }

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

    private fun malformedMapsPayload(key: String) = NavigationNotificationPayload(
        key = key,
        packageName = NavigationNotificationRouter.MAPS_PACKAGE,
        isOngoing = true,
        title = null,
        text = "Gira a la izquierda",
        sub = null,
        big = null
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

    private fun malformedWazePayload(key: String) = NavigationNotificationPayload(
        key = key,
        packageName = NavigationNotificationRouter.WAZE_PACKAGE,
        isOngoing = true,
        title = "Waze",
        text = "Gira a la derecha",
        sub = null,
        big = null
    )

    private fun wazeAlertPayload(key: String) = NavigationNotificationPayload(
        key = key,
        packageName = NavigationNotificationRouter.WAZE_PACKAGE,
        isOngoing = true,
        title = "Waze",
        text = "Hazard ahead in 500 m",
        sub = null,
        big = null
    )
}

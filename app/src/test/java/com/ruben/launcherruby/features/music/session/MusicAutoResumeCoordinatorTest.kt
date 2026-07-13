package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAutoResumeCoordinatorTest {

    @Test fun delayedSessionCanStillRequestPlay() {
        val coordinator = coordinator()
        coordinator.mark(SPOTIFY, nowMs = 0L)

        assertEquals(
            MusicAutoResumeCoordinator.Action.REQUEST_PLAY,
            coordinator.evaluate(SPOTIFY, playingOrBuffering = false, playAllowed = true, nowMs = 10_000L).action
        )
    }

    @Test fun dispatchedPlayDoesNotMeanReadyAndRetryWaitsThreeSeconds() {
        val coordinator = coordinator()
        coordinator.mark(SPOTIFY, nowMs = 0L)
        coordinator.recordPlayDispatched(SPOTIFY, nowMs = 1_000L)

        assertEquals(
            MusicAutoResumeCoordinator.Action.WAIT,
            coordinator.evaluate(SPOTIFY, false, true, nowMs = 3_999L).action
        )
        assertEquals(
            MusicAutoResumeCoordinator.Action.REQUEST_PLAY,
            coordinator.evaluate(SPOTIFY, false, true, nowMs = 4_000L).action
        )
    }

    @Test fun playbackConfirmationIsReadyExactlyOnce() {
        val coordinator = coordinator()
        coordinator.mark(SPOTIFY, nowMs = 0L)

        assertEquals(
            MusicAutoResumeCoordinator.Action.READY,
            coordinator.evaluate(SPOTIFY, true, true, nowMs = 10_000L).action
        )
        assertEquals(
            MusicAutoResumeCoordinator.Action.WAIT,
            coordinator.evaluate(SPOTIFY, true, true, nowMs = 10_001L).action
        )
    }

    @Test fun noMoreThanFivePlayAttemptsAreRequested() {
        val coordinator = coordinator()
        coordinator.mark(SPOTIFY, nowMs = 0L)

        repeat(5) { index ->
            val nowMs = index * 3_000L
            assertEquals(
                MusicAutoResumeCoordinator.Action.REQUEST_PLAY,
                coordinator.evaluate(SPOTIFY, false, true, nowMs).action
            )
            coordinator.recordPlayDispatched(SPOTIFY, nowMs)
        }

        assertEquals(
            MusicAutoResumeCoordinator.Action.WAIT,
            coordinator.evaluate(SPOTIFY, false, true, nowMs = 15_000L).action
        )
    }

    @Test fun requestExpiresAtThirtySeconds() {
        val coordinator = coordinator()
        coordinator.mark(SPOTIFY, nowMs = 0L)

        assertEquals(
            MusicAutoResumeCoordinator.Action.EXPIRED,
            coordinator.evaluate(SPOTIFY, false, true, nowMs = 30_000L).action
        )
        assertFalse(coordinator.hasPendingRequests())
    }

    @Test fun expireRemovesRequestsWithoutAnAvailableSession() {
        val coordinator = coordinator()
        coordinator.mark(SPOTIFY, nowMs = 0L)

        assertEquals(listOf(SPOTIFY), coordinator.expire(nowMs = 30_000L))
        assertFalse(coordinator.hasPendingRequests())
    }

    @Test fun newLaunchForSamePackageResetsAttemptsAndDeadline() {
        val coordinator = coordinator()
        coordinator.mark(SPOTIFY, nowMs = 0L)
        coordinator.recordPlayDispatched(SPOTIFY, nowMs = 1_000L)

        coordinator.mark(SPOTIFY, nowMs = 20_000L)

        val decision = coordinator.evaluate(SPOTIFY, false, true, nowMs = 20_000L)
        assertEquals(MusicAutoResumeCoordinator.Action.REQUEST_PLAY, decision.action)
        assertEquals(1, decision.attempt)
    }

    @Test fun manualCancellationPreventsLateReadiness() {
        val coordinator = coordinator()
        coordinator.mark(SPOTIFY, nowMs = 0L)

        assertTrue(coordinator.cancel(SPOTIFY))
        assertEquals(
            MusicAutoResumeCoordinator.Action.WAIT,
            coordinator.evaluate(SPOTIFY, true, true, nowMs = 10_000L).action
        )
    }

    private fun coordinator() = MusicAutoResumeCoordinator(
        windowMs = 30_000L,
        retryIntervalMs = 3_000L,
        maxAttempts = 5
    )

    private companion object {
        const val SPOTIFY = "com.spotify.music"
    }
}

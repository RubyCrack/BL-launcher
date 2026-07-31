package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapAutoCenterCoordinatorTest {

    @Test
    fun pause_staysPausedUntilExactFifteenSecondBoundary() {
        val states = mutableListOf<Boolean>()
        val transitions = mutableListOf<MapAutoCenterTransition>()
        val coordinator = MapAutoCenterCoordinator(
            onPausedChanged = states::add,
            onTransition = transitions::add
        )

        coordinator.pause(nowMs = 1_000L)

        assertTrue(coordinator.isPaused(nowMs = 15_999L))
        assertFalse(coordinator.isPaused(nowMs = 16_000L))
        assertEquals(listOf(true, false), states)
        assertEquals(
            listOf(MapAutoCenterTransition.PAUSE, MapAutoCenterTransition.EXPIRY),
            transitions
        )
    }

    @Test
    fun repeatedPause_replacesTheAbsoluteDeadline() {
        val coordinator = MapAutoCenterCoordinator()

        coordinator.pause(nowMs = 1_000L)
        coordinator.pause(nowMs = 10_000L)

        assertTrue(coordinator.isPaused(nowMs = 24_999L))
        assertFalse(coordinator.isPaused(nowMs = 25_000L))
    }

    @Test
    fun resume_immediatelyRestoresFollowingAndNotifiesOnlyStateChanges() {
        val states = mutableListOf<Boolean>()
        val transitions = mutableListOf<MapAutoCenterTransition>()
        val coordinator = MapAutoCenterCoordinator(
            onPausedChanged = states::add,
            onTransition = transitions::add
        )

        coordinator.pause(nowMs = 1_000L)
        coordinator.pause(nowMs = 2_000L)
        coordinator.resume()
        coordinator.resume()

        assertFalse(coordinator.isPaused(nowMs = 2_000L))
        assertEquals(listOf(true, false), states)
        assertEquals(
            listOf(MapAutoCenterTransition.PAUSE, MapAutoCenterTransition.MANUAL_RESUME),
            transitions
        )
    }

    @Test
    fun release_clearsPauseAndIgnoresFuturePauseRequests() {
        val states = mutableListOf<Boolean>()
        val transitions = mutableListOf<MapAutoCenterTransition>()
        val coordinator = MapAutoCenterCoordinator(
            onPausedChanged = states::add,
            onTransition = transitions::add
        )
        coordinator.pause(nowMs = 1_000L)

        coordinator.release()
        coordinator.pause(nowMs = 2_000L)

        assertFalse(coordinator.isPaused(nowMs = 2_000L))
        assertEquals(listOf(true, false), states)
        assertEquals(listOf(MapAutoCenterTransition.PAUSE), transitions)
    }
}

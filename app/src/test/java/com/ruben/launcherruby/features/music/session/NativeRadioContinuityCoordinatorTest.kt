package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeRadioContinuityCoordinatorTest {

    @Test
    fun `pending continuity survives replacement of its UI owner`() {
        val coordinator = NativeRadioContinuityCoordinator(windowMs = 10_000L)
        assertTrue(
            coordinator.recordLaunch(
                packageName = "com.jancar.radio",
                isNativeRadio = true,
                launched = true,
                nowMs = 1_000L
            )
        )
        assertNull(
            coordinator.evaluate(
                homeForeground = false,
                radioActive = true,
                noMediaActive = false,
                nowMs = 2_000L
            )
        )

        // The first Home/MusicManager may be destroyed here. The process coordinator remains.
        assertEquals(
            NativeRadioContinuityGate.Recovery("com.jancar.radio", ageMs = 3_000L),
            coordinator.evaluate(
                homeForeground = true,
                radioActive = false,
                noMediaActive = true,
                nowMs = 4_000L
            )
        )
    }

    @Test
    fun `only a successful native radio launch arms continuity`() {
        val coordinator = NativeRadioContinuityCoordinator(windowMs = 10_000L)

        assertFalse(coordinator.recordLaunch("com.jancar.radio", true, launched = false, nowMs = 1_000L))
        assertFalse(coordinator.recordLaunch("com.spotify.music", false, launched = true, nowMs = 2_000L))
    }
    @Test fun choosingAnotherAppCancelsPendingRadioContinuity() {
        val coordinator = NativeRadioContinuityCoordinator(10_000L)
        coordinator.recordLaunch("com.jancar.radio", true, true, 1_000L)
        coordinator.evaluate(false, true, false, 2_000L)
        coordinator.recordLaunch("com.spotify.music", false, true, 2_500L)
        assertNull(coordinator.evaluate(true, false, true, 3_000L))
    }

}

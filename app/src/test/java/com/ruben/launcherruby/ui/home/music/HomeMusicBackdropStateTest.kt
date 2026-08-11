package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicBackdropStateTest {

    @Test
    fun repeatedCurrentArtworkDoesNotCreateAnotherRequest() {
        val state = HomeMusicBackdropState()
        val token = state.begin(ArtworkIdentity(1, 2))!!

        assertTrue(state.complete(token))
        assertNull(state.begin(ArtworkIdentity(1, 2)))
    }

    @Test
    fun staleCompletionIsRejected() {
        val state = HomeMusicBackdropState()
        val old = state.begin(ArtworkIdentity(1, 1))!!

        state.begin(ArtworkIdentity(2, 1))!!

        assertFalse(state.complete(old))
    }

    @Test
    fun pauseCancelsPendingButKeepsDisplayedIdentity() {
        val state = HomeMusicBackdropState()
        val shown = state.begin(ArtworkIdentity(1, 1))!!
        state.complete(shown)
        state.begin(ArtworkIdentity(2, 1))!!

        state.cancelPending()

        assertTrue(state.hasCurrent(ArtworkIdentity(1, 1)))
        assertTrue(state.isShowing)
    }
}

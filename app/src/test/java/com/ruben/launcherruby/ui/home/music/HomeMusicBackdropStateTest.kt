package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

        state.pause()

        assertTrue(state.hasCurrent(ArtworkIdentity(1, 1)))
        assertTrue(state.isShowing)
        assertNull(state.begin(ArtworkIdentity(2, 1)))
    }

    @Test
    fun explicitResumeReopensProcessingAfterPauseBarrier() {
        val state = HomeMusicBackdropState()
        val shown = state.begin(ArtworkIdentity(1, 1))!!
        state.complete(shown)
        state.pause()

        state.resume()

        assertNotNull(state.begin(ArtworkIdentity(2, 1)))
        assertTrue(state.hasCurrent(ArtworkIdentity(1, 1)))
    }

    @Test
    fun uiHiddenTrimCancelsPendingButKeepsDisplayedIdentityDeduplicated() {
        val state = HomeMusicBackdropState()
        val artworkA = ArtworkIdentity(1, 1)
        val shown = state.begin(artworkA)!!
        state.complete(shown)
        state.begin(ArtworkIdentity(2, 1))!!

        state.trimMemory()

        assertTrue(state.hasCurrent(artworkA))
        assertTrue(state.isShowing)
        assertNull(state.begin(artworkA))
    }

    @Test
    fun replacementRequestKeepsPreviousIdentityUntilCompletion() {
        val state = HomeMusicBackdropState()
        val artworkA = ArtworkIdentity(1, 1)
        val artworkB = ArtworkIdentity(2, 1)
        state.complete(state.begin(artworkA)!!)

        val replacement = state.begin(artworkB)!!

        assertTrue(state.hasCurrent(artworkA))
        assertTrue(state.complete(replacement))
        assertTrue(state.hasCurrent(artworkB))
    }

    @Test
    fun returningToDisplayedArtworkInvalidatesPendingReplacement() {
        val state = HomeMusicBackdropState()
        val artworkA = ArtworkIdentity(1, 1)
        val artworkB = ArtworkIdentity(2, 1)
        state.complete(state.begin(artworkA)!!)
        val pendingB = state.begin(artworkB)!!

        assertNull(state.begin(artworkA))

        assertFalse(state.isPending(pendingB))
        assertFalse(state.complete(pendingB))
        assertTrue(state.hasCurrent(artworkA))
    }

    @Test
    fun pendingNullOnNormalResumeKeepsDisplayedArtwork() {
        val refresh = HomeMusicBackdropRefreshState()
        val presentation = HomeMusicBackdropPresentationKey("RUBEN", 2, "artwork")

        assertEquals(
            HomeMusicBackdropRefreshAction.SUBMIT_ARTWORK,
            refresh.resolve(presentation, hasCurrentRealArtwork = true)
        )
        assertEquals(
            HomeMusicBackdropRefreshAction.KEEP_CURRENT,
            refresh.resolve(presentation, hasCurrentRealArtwork = false)
        )
    }

    @Test
    fun explicitProfileOrStyleChangeWithoutArtworkFallsBack() {
        val refresh = HomeMusicBackdropRefreshState()
        refresh.resolve(
            HomeMusicBackdropPresentationKey("RUBEN", 2, "artwork"),
            hasCurrentRealArtwork = true
        )

        assertEquals(
            HomeMusicBackdropRefreshAction.FALLBACK,
            refresh.resolve(
                HomeMusicBackdropPresentationKey("PAPA", 2, "gradient"),
                hasCurrentRealArtwork = false
            )
        )
    }

    @Test
    fun decorativeWorkGateRequiresExplicitResume() {
        val lifecycle = HomeMusicPresentationLifecycleState(initiallyResumed = true)
        lifecycle.pause()

        assertFalse(lifecycle.allowsDecorativeWork)

        lifecycle.resume()

        assertTrue(lifecycle.allowsDecorativeWork)
    }
}

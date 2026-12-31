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
        val identity = request(ArtworkIdentity(1, 2))
        val token = state.begin(identity)!!

        assertTrue(state.complete(token))
        assertNull(state.begin(identity))
    }

    @Test
    fun staleCompletionIsRejected() {
        val state = HomeMusicBackdropState()
        val old = state.begin(request(ArtworkIdentity(1, 1)))!!

        state.begin(request(ArtworkIdentity(2, 1)))!!

        assertFalse(state.complete(old))
    }

    @Test
    fun pauseCancelsPendingButKeepsDisplayedIdentity() {
        val state = HomeMusicBackdropState()
        val shownIdentity = request(ArtworkIdentity(1, 1))
        val shown = state.begin(shownIdentity)!!
        state.complete(shown)
        state.begin(request(ArtworkIdentity(2, 1)))!!

        state.pause()

        assertTrue(state.hasCurrent(shownIdentity))
        assertTrue(state.isShowing)
        assertNull(state.begin(request(ArtworkIdentity(2, 1))))
    }

    @Test
    fun explicitResumeReopensProcessingAfterPauseBarrier() {
        val state = HomeMusicBackdropState()
        val shownIdentity = request(ArtworkIdentity(1, 1))
        val shown = state.begin(shownIdentity)!!
        state.complete(shown)
        state.pause()

        state.resume()

        assertNotNull(state.begin(request(ArtworkIdentity(2, 1))))
        assertTrue(state.hasCurrent(shownIdentity))
    }

    @Test
    fun uiHiddenTrimRetiresDisplayedIdentityAndAllowsRebuildingTheSameArtwork() {
        val state = HomeMusicBackdropState()
        val artworkA = request(ArtworkIdentity(1, 1))
        val shown = state.begin(artworkA)!!
        state.complete(shown)
        val pending = state.begin(request(ArtworkIdentity(2, 1)))!!

        state.pause()
        state.trimMemory()

        assertFalse(state.complete(pending))
        assertFalse(state.isShowing)
        state.resume()
        assertNotNull(state.begin(artworkA))
    }

    @Test
    fun visibleTrimClearsPreviousArtworkOnlyWhenCancellingItsReplacement() {
        val state = HomeMusicBackdropState()
        val artworkA = request(ArtworkIdentity(1, 1))
        val artworkB = request(ArtworkIdentity(2, 1))
        state.complete(state.begin(artworkA)!!)
        state.trimMemory()
        assertTrue(state.hasCurrent(artworkA))

        val replacement = state.begin(artworkB)!!
        state.trimMemory()
        assertFalse(state.isShowing)
        assertFalse(state.complete(replacement))
        assertNotNull(state.begin(artworkB))
    }

    @Test
    fun replacementRequestKeepsPreviousIdentityUntilCompletion() {
        val state = HomeMusicBackdropState()
        val artworkA = request(ArtworkIdentity(1, 1))
        val artworkB = request(ArtworkIdentity(2, 1))
        state.complete(state.begin(artworkA)!!)

        val replacement = state.begin(artworkB)!!

        assertTrue(state.hasCurrent(artworkA))
        assertTrue(state.complete(replacement))
        assertTrue(state.hasCurrent(artworkB))
    }

    @Test
    fun returningToDisplayedArtworkInvalidatesPendingReplacement() {
        val state = HomeMusicBackdropState()
        val artworkA = request(ArtworkIdentity(1, 1))
        val artworkB = request(ArtworkIdentity(2, 1))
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

    @Test
    fun viewportChangeForSameArtworkClearsDisplayedBackdropBeforeRerender() {
        val state = HomeMusicBackdropState()
        val artwork = ArtworkIdentity(8, 3)
        val original = request(artwork, width = 500, height = 180)
        state.complete(state.begin(original)!!)
        val movedForeground = request(artwork, width = 600, height = 180)

        assertTrue(state.clearIfGeometryChanged(movedForeground.geometry))
        assertFalse(state.isShowing)
        assertFalse(state.hasCurrent(original))
        assertNotNull(state.begin(movedForeground))
    }

    private fun request(
        artwork: ArtworkIdentity,
        width: Int = 100,
        height: Int = 100,
        profile: HomeMusicBackdropProfile = HomeMusicBackdropProfile.CLASSIC
    ): HomeMusicBackdropRequestKey {
        val geometry = HomeMusicBackdropGeometry(profile, width, height)
        return HomeMusicBackdropRequestKey(artwork, geometry)
    }
}

package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicPresentationPolicyTest {

    @Test
    fun validTimelineShowsOnlyTheSelectedStyle() {
        val line = HomeMusicPresentationPolicy.timeline(
            isRadio = false,
            durationMs = 172_000L,
            style = "line"
        )
        val block = HomeMusicPresentationPolicy.timeline(
            isRadio = false,
            durationMs = 172_000L,
            style = "block"
        )
        val ring = HomeMusicPresentationPolicy.timeline(
            isRadio = false,
            durationMs = 172_000L,
            style = "ring"
        )

        assertTrue(line.showLine)
        assertFalse(line.showBlock)
        assertFalse(line.showRing)
        assertTrue(block.showBlock)
        assertTrue(ring.showRing)
        assertTrue(line.showTimes && block.showTimes && ring.showTimes)
    }

    @Test
    fun pausedTrackKeepsItsTimelineVisible() {
        val presentation = HomeMusicPresentationPolicy.timeline(
            isRadio = false,
            durationMs = 172_000L,
            style = "block"
        )

        assertTrue(presentation.showBlock)
        assertTrue(presentation.showTimes)
    }

    @Test
    fun missingDurationAndRadioHideEveryTimelineElement() {
        val missingDuration = HomeMusicPresentationPolicy.timeline(
            isRadio = false,
            durationMs = 0L,
            style = "line"
        )
        val radio = HomeMusicPresentationPolicy.timeline(
            isRadio = true,
            durationMs = 172_000L,
            style = "ring"
        )

        listOf(missingDuration, radio).forEach { presentation ->
            assertFalse(presentation.showLine)
            assertFalse(presentation.showBlock)
            assertFalse(presentation.showRing)
            assertFalse(presentation.showTimes)
        }
    }

    @Test
    fun radioSurfaceOnlyResumesAPausedStation() {
        assertFalse(
            HomeMusicPresentationPolicy.shouldToggleSurface(
                isRadio = true,
                isPlaying = true
            )
        )
        assertTrue(
            HomeMusicPresentationPolicy.shouldToggleSurface(
                isRadio = true,
                isPlaying = false
            )
        )
        assertTrue(
            HomeMusicPresentationPolicy.shouldToggleSurface(
                isRadio = false,
                isPlaying = true
            )
        )
    }

    @Test
    fun seekRequiresANonRadioTimelineForLineBlockOrRing() {
        assertTrue(
            HomeMusicPresentationPolicy.canSeek(
                isRadio = false,
                supportsSeek = true,
                durationMs = 172_000L,
                style = "line"
            )
        )
        assertTrue(
            HomeMusicPresentationPolicy.canSeek(
                isRadio = false,
                supportsSeek = true,
                durationMs = 172_000L,
                style = "block"
            )
        )
        assertTrue(
            HomeMusicPresentationPolicy.canSeek(
                isRadio = false,
                supportsSeek = true,
                durationMs = 172_000L,
                style = "ring"
            )
        )
        assertFalse(
            HomeMusicPresentationPolicy.canSeek(
                isRadio = true,
                supportsSeek = true,
                durationMs = 172_000L,
                style = "line"
            )
        )
    }

    @Test
    fun controlsVisibilityShowsNormalMusicAndSkippableOrNativeRadio() {
        assertTrue(
            HomeMusicPresentationPolicy.shouldShowControls(
                isRadio = false,
                isNativeRadioWithoutArtwork = false,
                usesSkip = false
            )
        )
        assertTrue(
            HomeMusicPresentationPolicy.shouldShowControls(
                isRadio = true,
                isNativeRadioWithoutArtwork = true,
                usesSkip = true
            )
        )
        assertFalse(
            HomeMusicPresentationPolicy.shouldShowControls(
                isRadio = true,
                isNativeRadioWithoutArtwork = false,
                usesSkip = false
            )
        )
    }
}

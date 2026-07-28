package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicTextAnimationPolicyTest {

    @Test fun firstValue_isAppliedWithoutAnimation() {
        assertFalse(
            MusicTextAnimationPolicy.shouldAnimate(
                previousText = null,
                nextText = "Midnight City",
                motionAllowed = true,
                isPlaying = true
            )
        )
    }

    @Test fun unchangedValueAfterResume_doesNotAnimate() {
        assertFalse(
            MusicTextAnimationPolicy.shouldAnimate(
                previousText = "Midnight City",
                nextText = "Midnight City",
                motionAllowed = true,
                isPlaying = true
            )
        )
    }

    @Test fun changedValueWhilePlaying_animates() {
        assertTrue(
            MusicTextAnimationPolicy.shouldAnimate(
                previousText = "Midnight City",
                nextText = "Intro",
                motionAllowed = true,
                isPlaying = true
            )
        )
    }

    @Test fun changedValueWhilePaused_doesNotAnimate() {
        assertFalse(
            MusicTextAnimationPolicy.shouldAnimate(
                previousText = "Midnight City",
                nextText = "Intro",
                motionAllowed = true,
                isPlaying = false
            )
        )
    }

    @Test fun changedValueWithMotionDisabled_doesNotAnimate() {
        assertFalse(
            MusicTextAnimationPolicy.shouldAnimate(
                previousText = "Midnight City",
                nextText = "Intro",
                motionAllowed = false,
                isPlaying = true
            )
        )
    }

    @Test fun emptyPreviousValue_isARealChangeAfterInitialization() {
        assertTrue(
            MusicTextAnimationPolicy.shouldAnimate(
                previousText = "",
                nextText = "Midnight City",
                motionAllowed = true,
                isPlaying = true
            )
        )
    }
}

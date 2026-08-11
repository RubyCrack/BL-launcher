package com.ruben.launcherruby.ui.views

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimatedGradientAnimationPolicyTest {
    @Test
    fun goneView_neverKeepsAnimatorActiveEvenWhenAttachedVisibleAndDesired() {
        assertFalse(
            AnimatedGradientAnimationPolicy.shouldAnimate(
                animationDesired = true,
                attachedToWindow = true,
                windowVisible = true,
                viewVisible = false
            )
        )
    }

    @Test
    fun visibleAttachedView_runsOnlyWhenTheControllerStillDesiresAnimation() {
        assertTrue(
            AnimatedGradientAnimationPolicy.shouldAnimate(
                animationDesired = true,
                attachedToWindow = true,
                windowVisible = true,
                viewVisible = true
            )
        )
        assertFalse(
            AnimatedGradientAnimationPolicy.shouldAnimate(
                animationDesired = false,
                attachedToWindow = true,
                windowVisible = true,
                viewVisible = true
            )
        )
    }

    @Test
    fun detachedOrHiddenWindow_neverRunsTheAnimator() {
        assertFalse(
            AnimatedGradientAnimationPolicy.shouldAnimate(
                animationDesired = true,
                attachedToWindow = false,
                windowVisible = true,
                viewVisible = true
            )
        )
        assertFalse(
            AnimatedGradientAnimationPolicy.shouldAnimate(
                animationDesired = true,
                attachedToWindow = true,
                windowVisible = false,
                viewVisible = true
            )
        )
    }
}

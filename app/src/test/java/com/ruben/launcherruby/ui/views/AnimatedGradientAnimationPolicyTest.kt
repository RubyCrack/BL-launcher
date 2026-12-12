package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.core.thermal.ThermalLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimatedGradientAnimationPolicyTest {
    @Test
    fun decorativeBackgroundLimitsWakeupsAndPreservesCanvasCalibration() {
        for (canvasInterval in listOf(90L, 66L, 50L)) {
            val normalInterval = AnimatedGradientAnimationPolicy.frameIntervalMs(false, canvasInterval)
            assertEquals(300L, 30_000L / normalInterval)
            assertEquals(canvasInterval, AnimatedGradientAnimationPolicy.frameIntervalMs(true, canvasInterval))
        }
    }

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

    @Test
    fun warmThermalThrottlesFastCanvasAndHotStopsAnimation() {
        assertEquals(
            50L,
            AnimatedGradientAnimationPolicy.frameIntervalMs(
                canvasMode = true,
                canvasIntervalMs = 34L,
                thermalLevel = ThermalLevel.WARM
            )
        )
        assertEquals(
            100L,
            AnimatedGradientAnimationPolicy.frameIntervalMs(
                canvasMode = false,
                canvasIntervalMs = 34L,
                thermalLevel = ThermalLevel.WARM
            )
        )
        assertFalse(
            AnimatedGradientAnimationPolicy.shouldAnimate(
                animationDesired = true,
                attachedToWindow = true,
                windowVisible = true,
                viewVisible = true,
                thermalLevel = ThermalLevel.HOT
            )
        )
    }

    @Test
    fun musicPanelPresentationSnapsSoftAndMediumToSharedSlowCadenceWhileKeepingHighAt50Ms() {
        assertEquals(100L, AnimatedGradientAnimationPolicy.frameIntervalMs(true, 90L, ThermalLevel.NORMAL, true))
        assertEquals(100L, AnimatedGradientAnimationPolicy.frameIntervalMs(true, 66L, ThermalLevel.NORMAL, true))
        assertEquals(50L, AnimatedGradientAnimationPolicy.frameIntervalMs(true, 50L, ThermalLevel.NORMAL, true))
    }
}

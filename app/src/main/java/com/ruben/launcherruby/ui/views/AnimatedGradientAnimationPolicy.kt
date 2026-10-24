package com.ruben.launcherruby.ui.views

internal object AnimatedGradientAnimationPolicy {
    fun frameIntervalMs(canvasMode: Boolean, canvasIntervalMs: Long): Long =
        if (canvasMode) canvasIntervalMs.coerceAtLeast(34L) else 100L

    fun shouldAnimate(
        animationDesired: Boolean,
        attachedToWindow: Boolean,
        windowVisible: Boolean,
        viewVisible: Boolean
    ): Boolean = animationDesired && attachedToWindow && windowVisible && viewVisible
}

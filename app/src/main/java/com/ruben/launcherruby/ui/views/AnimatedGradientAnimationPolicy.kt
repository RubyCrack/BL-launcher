package com.ruben.launcherruby.ui.views

internal object AnimatedGradientAnimationPolicy {
    fun shouldAnimate(
        animationDesired: Boolean,
        attachedToWindow: Boolean,
        windowVisible: Boolean,
        viewVisible: Boolean
    ): Boolean = animationDesired && attachedToWindow && windowVisible && viewVisible
}

package com.ruben.launcherruby.ui.home.music

internal object HomeMusicBackdropTransitionPolicy {
    fun allowsCrossfade(
        startupMotionAllowed: Boolean,
        transitionsEnabled: Boolean,
        thermalHot: Boolean,
        suppressedBySpeed: Boolean,
        reverseActive: Boolean
    ): Boolean = startupMotionAllowed &&
        transitionsEnabled &&
        !thermalHot &&
        !suppressedBySpeed &&
        !reverseActive
}

internal class HomeMusicBackdropTransitionState {
    var isActive = false
        private set

    fun start() {
        isActive = true
    }

    fun finish() {
        isActive = false
    }

    fun collapseIfBlocked(transitionAllowed: Boolean): Boolean {
        if (!isActive || transitionAllowed) return false
        isActive = false
        return true
    }
}

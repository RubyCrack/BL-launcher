package com.ruben.launcherruby.ui.home.theme

internal object HomeTransitionMotionPolicy {
    fun allowsTransition(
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


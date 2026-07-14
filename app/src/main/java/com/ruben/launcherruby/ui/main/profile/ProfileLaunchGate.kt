package com.ruben.launcherruby.ui.main.profile

internal object ProfileLaunchGate {
    fun canLaunch(
        isResumed: Boolean,
        isFinishing: Boolean,
        isDestroyed: Boolean,
        selectionActive: Boolean
    ): Boolean = isResumed && !isFinishing && !isDestroyed && selectionActive
}

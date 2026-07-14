package com.ruben.launcherruby.ui.main.profile

internal class ProfileLaunchGate {
    private var generation = 0L

    fun beginSelection(): Long = ++generation

    fun cancelSelection() {
        generation++
    }

    fun canLaunch(
        token: Long,
        isResumed: Boolean,
        isFinishing: Boolean,
        isDestroyed: Boolean,
        selectionActive: Boolean
    ): Boolean = token == generation &&
        isResumed &&
        !isFinishing &&
        !isDestroyed &&
        selectionActive
}

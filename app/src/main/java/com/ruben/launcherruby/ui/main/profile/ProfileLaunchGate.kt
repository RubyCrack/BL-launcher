package com.ruben.launcherruby.ui.main.profile

internal class ProfileLaunchGate {
    private var generation = 0L
    private var activeToken: Long? = null
    val isSelectionActive: Boolean get() = activeToken != null

    fun beginSelection(): Long? {
        if (activeToken != null) return null
        return (++generation).also { activeToken = it }
    }

    fun cancelSelection() {
        generation++
        activeToken = null
    }

    fun canLaunch(
        token: Long,
        isResumed: Boolean,
        isFinishing: Boolean,
        isDestroyed: Boolean,
        selectionActive: Boolean = isSelectionActive
    ): Boolean = token == activeToken &&
        isResumed &&
        !isFinishing &&
        !isDestroyed &&
        selectionActive
}

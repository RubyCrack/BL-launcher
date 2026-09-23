package com.ruben.launcherruby.ui.settings

internal enum class MusicCanvasPausedReason { BACKGROUND, MOTION }

internal object MusicCanvasStatusPolicy {
    fun pausedReason(
        storedOn: Boolean,
        backgroundAvailable: Boolean,
        motionEnabled: Boolean
    ): MusicCanvasPausedReason? = when {
        !storedOn -> null
        !backgroundAvailable -> MusicCanvasPausedReason.BACKGROUND
        !motionEnabled -> MusicCanvasPausedReason.MOTION
        else -> null
    }
}

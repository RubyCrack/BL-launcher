package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.ui.common.MusicFrameCadence

internal object MiniEqualizerMotionPolicy {
    fun intervalMs(
        hostResumed: Boolean,
        startupMotionAllowed: Boolean,
        ambientMotionEnabled: Boolean,
        thermalLevel: ThermalLevel,
        suppressedBySpeed: Boolean,
        reverseActive: Boolean,
        sharesMusicFrames: Boolean
    ): Long? = if (hostResumed && startupMotionAllowed && ambientMotionEnabled &&
        !suppressedBySpeed && !reverseActive
    ) {
        val minInterval = if (sharesMusicFrames) MusicFrameCadence.FOREGROUND_INTERVAL_MS
            else ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS
        ThermalRenderBudget.intervalMs(thermalLevel, minInterval)
    } else null
}

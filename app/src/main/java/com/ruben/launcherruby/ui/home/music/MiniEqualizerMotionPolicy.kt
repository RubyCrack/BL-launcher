package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget

internal object MiniEqualizerMotionPolicy {
    fun intervalMs(
        hostResumed: Boolean,
        startupMotionAllowed: Boolean,
        ambientMotionEnabled: Boolean,
        thermalLevel: ThermalLevel,
        suppressedBySpeed: Boolean,
        reverseActive: Boolean
    ): Long? = if (hostResumed && startupMotionAllowed && ambientMotionEnabled &&
        !suppressedBySpeed && !reverseActive
    ) ThermalRenderBudget.intervalMs(thermalLevel) else null
}

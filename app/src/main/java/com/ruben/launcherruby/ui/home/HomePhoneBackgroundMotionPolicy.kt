package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.thermal.ThermalLevel

internal object HomePhoneBackgroundMotionPolicy {
    fun shouldAnimate(
        ambientMotionEnabled: Boolean,
        thermalLevel: ThermalLevel
    ): Boolean = ambientMotionEnabled && thermalLevel != ThermalLevel.HOT
}

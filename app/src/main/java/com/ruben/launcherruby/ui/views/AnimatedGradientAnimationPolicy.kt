package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget

internal object AnimatedGradientAnimationPolicy {
    fun frameIntervalMs(
        canvasMode: Boolean,
        canvasIntervalMs: Long,
        thermalLevel: ThermalLevel = LauncherEventBus.health.value.thermalLevel
    ): Long {
        val base = if (canvasMode) canvasIntervalMs.coerceAtLeast(34L) else 100L
        return ThermalRenderBudget.intervalMs(thermalLevel, base) ?: base
    }

    fun shouldAnimate(
        animationDesired: Boolean,
        attachedToWindow: Boolean,
        windowVisible: Boolean,
        viewVisible: Boolean,
        thermalLevel: ThermalLevel = LauncherEventBus.health.value.thermalLevel
    ): Boolean =
        animationDesired &&
            attachedToWindow &&
            windowVisible &&
            viewVisible &&
            thermalLevel != ThermalLevel.HOT
}

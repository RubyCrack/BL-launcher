package com.ruben.launcherruby.ui.views

import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.ui.common.MusicFrameCadence

internal object AnimatedGradientAnimationPolicy {
    const val MIN_FRAME_INTERVAL_MS = ThermalRenderBudget.STRICT_30FPS_FRAME_INTERVAL_MS

    fun frameIntervalMs(
        canvasMode: Boolean,
        canvasIntervalMs: Long,
        thermalLevel: ThermalLevel = LauncherEventBus.health.value.thermalLevel,
        musicPanelPresentation: Boolean = false
    ): Long {
        val base = if (canvasMode) canvasIntervalMs.coerceAtLeast(MIN_FRAME_INTERVAL_MS) else 100L
        val interval = ThermalRenderBudget.intervalMs(thermalLevel, base) ?: base
        if (!musicPanelPresentation || interval == MusicFrameCadence.FOREGROUND_INTERVAL_MS) return interval
        return MusicFrameCadence.SLOW_BACKGROUND_INTERVAL_MS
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

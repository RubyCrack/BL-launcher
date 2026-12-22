package com.ruben.launcherruby.core.thermal

enum class ThermalLevel {
    NORMAL,
    WARM,
    HOT
}

object ThermalRenderBudget {
    const val NORMAL_FRAME_INTERVAL_MS = 33L
    const val STRICT_30FPS_FRAME_INTERVAL_MS = 34L
    const val WARM_FRAME_INTERVAL_MS = 50L

    fun intervalMs(level: ThermalLevel): Long? = when (level) {
        ThermalLevel.NORMAL -> NORMAL_FRAME_INTERVAL_MS
        ThermalLevel.WARM -> WARM_FRAME_INTERVAL_MS
        ThermalLevel.HOT -> null
    }

    fun intervalMs(level: ThermalLevel, minIntervalMs: Long): Long? =
        intervalMs(level)?.coerceAtLeast(minIntervalMs)
}

package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryFormatter

data class ClassicSpeedometerState(
    val displayText: String,
    val needleFraction: Float,
    val hasData: Boolean,
) {
    companion object {
        fun from(speedKmh: Int?, inKm: Boolean = true): ClassicSpeedometerState {
            if (speedKmh == null || speedKmh < 0) return ClassicSpeedometerState("--", 0f, false)

            val needle = speedKmh.coerceAtMost(180)
            return ClassicSpeedometerState(HomeTelemetryFormatter.formatSpeed(speedKmh, inKm), needle / 180f, true)
        }
    }
}

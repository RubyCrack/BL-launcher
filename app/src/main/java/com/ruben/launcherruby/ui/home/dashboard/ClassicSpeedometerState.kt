package com.ruben.launcherruby.ui.home.dashboard

data class ClassicSpeedometerState(
    val displayText: String,
    val needleSpeedKmh: Int,
    val needleFraction: Float
) {
    companion object {
        fun from(speedKmh: Int?): ClassicSpeedometerState {
            if (speedKmh == null || speedKmh < 0) return ClassicSpeedometerState("--", 0, 0f)

            val needle = speedKmh.coerceAtMost(180)
            return ClassicSpeedometerState(speedKmh.toString(), needle, needle / 180f)
        }
    }
}

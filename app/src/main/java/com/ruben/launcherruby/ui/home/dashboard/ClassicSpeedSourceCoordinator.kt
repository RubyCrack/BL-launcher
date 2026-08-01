package com.ruben.launcherruby.ui.home.dashboard

data class ClassicSpeedUpdate(
    val shouldRender: Boolean,
    val speedKmh: Int?
)

class ClassicSpeedSourceCoordinator {
    private var latestGpsSpeedKmh: Int? = null
    private var telemetryOwnsDisplay = false

    fun onGps(speedText: String): ClassicSpeedUpdate {
        latestGpsSpeedKmh = speedText.toIntOrNull()?.takeIf { it >= 0 }
        return if (telemetryOwnsDisplay) {
            ClassicSpeedUpdate(shouldRender = false, speedKmh = null)
        } else {
            ClassicSpeedUpdate(shouldRender = true, speedKmh = latestGpsSpeedKmh)
        }
    }

    fun onTelemetry(
        hasVehicleSpeed: Boolean,
        speedKmh: Int
    ): ClassicSpeedUpdate {
        telemetryOwnsDisplay = hasVehicleSpeed
        return if (telemetryOwnsDisplay) {
            ClassicSpeedUpdate(shouldRender = true, speedKmh = speedKmh.coerceAtLeast(0))
        } else {
            ClassicSpeedUpdate(shouldRender = true, speedKmh = latestGpsSpeedKmh)
        }
    }
}

package com.ruben.launcherruby.ui.home.dashboard

data class HomeSpeedUpdate(
    val shouldRender: Boolean,
    val speedKmh: Int?
)

class HomeSpeedSourceCoordinator {
    private var latestGpsSpeedKmh: Int? = null
    private var telemetryOwnsDisplay = false
    var speedKmh: Int? = null
        private set

    fun onGps(speedKmh: Int?): HomeSpeedUpdate {
        latestGpsSpeedKmh = speedKmh?.takeIf { it >= 0 }
        return if (telemetryOwnsDisplay) {
            HomeSpeedUpdate(shouldRender = false, speedKmh = null)
        } else {
            render(latestGpsSpeedKmh)
        }
    }

    fun onTelemetry(speedKmh: Int?): HomeSpeedUpdate {
        telemetryOwnsDisplay = speedKmh != null && speedKmh >= 0
        return if (telemetryOwnsDisplay) {
            render(speedKmh)
        } else {
            render(latestGpsSpeedKmh)
        }
    }
    private fun render(speedKmh: Int?): HomeSpeedUpdate {
        this.speedKmh = speedKmh
        return HomeSpeedUpdate(true, speedKmh)
    }
}

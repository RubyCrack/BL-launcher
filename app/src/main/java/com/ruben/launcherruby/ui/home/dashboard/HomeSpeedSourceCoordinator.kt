package com.ruben.launcherruby.ui.home.dashboard

class HomeSpeedSourceCoordinator {
    private var latestGpsSpeedKmh: Int? = null
    private var telemetryOwnsDisplay = false
    private var initialized = false
    var speedKmh: Int? = null
        private set

    fun onGps(speedKmh: Int?): Boolean {
        latestGpsSpeedKmh = speedKmh?.takeIf { it >= 0 }
        return !telemetryOwnsDisplay && updateSpeed(latestGpsSpeedKmh)
    }

    fun onTelemetry(speedKmh: Int?): Boolean {
        telemetryOwnsDisplay = speedKmh != null && speedKmh >= 0
        return updateSpeed(if (telemetryOwnsDisplay) speedKmh else latestGpsSpeedKmh)
    }

    private fun updateSpeed(speedKmh: Int?): Boolean {
        if (initialized && this.speedKmh == speedKmh) return false
        initialized = true
        this.speedKmh = speedKmh
        return true
    }
}

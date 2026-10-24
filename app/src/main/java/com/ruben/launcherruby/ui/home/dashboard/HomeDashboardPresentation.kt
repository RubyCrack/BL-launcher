package com.ruben.launcherruby.ui.home.dashboard

import android.view.View
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState

/** UI owned by the selected dashboard; shared services and collectors remain in Home. */
interface HomeDashboardPresentation {
    val dashboardType: String
    val frameSection: String
    val root: View
    fun bindShell()
    fun renderTelemetry(state: TelemetryUiState, nowMs: Long)
    fun renderWeather(state: WeatherUiState)
    fun onGpsSpeed(speedKmh: Int?)
    fun setSpeedUnit(inKm: Boolean)
    /** Decorative needle only; numeric readings remain owned by real telemetry. */
    fun renderSweep(rpm: Int, speed: Int?)
    fun invalidateTelemetryCache() {}
    fun start() {}
    fun resume() {}
    fun pause() {}
    fun destroy() {}
}

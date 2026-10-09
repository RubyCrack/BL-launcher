package com.ruben.launcherruby.ui.home.dashboard

import android.view.View
import com.ruben.launcherruby.ui.home.TelemetryUiState
import com.ruben.launcherruby.ui.home.WeatherUiState

/** UI owned by the selected dashboard; shared services and collectors remain in Home. */
interface HomeDashboardPresentation {
    val root: View
    fun renderTelemetry(state: TelemetryUiState, nowMs: Long)
    fun renderWeather(state: WeatherUiState)
    fun onGpsSpeed(speedKmh: Int?)
    fun setSpeedUnit(inKm: Boolean)
    fun renderSweep(rpm: Int, speed: Int?)
    fun invalidateTelemetryCache() {}
    fun start() {}
    fun resume() {}
    fun pause() {}
    fun destroy() {}
}

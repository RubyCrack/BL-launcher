package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager

data class TelemetryUiState(
    val status: LauncherEventBus.TelemetryStatus = LauncherEventBus.TelemetryStatus.UNKNOWN,
    val statusDetail: String = "Iniciando telemetría...",
    val rpm: Int = 0,
    val rpmText: String = "--",
    val rpmBorderColor: Int = android.graphics.Color.parseColor("#33FFFFFF"),
    val speedText: String = "--",
    val boostText: String = "-- bar",
    val coolantText: String = "--",
    val loadText: String = "--",
    val voltageText: String = "--",
    val isTimeout: Boolean = false,
    val requiresWeatherFallback: Boolean = false,
    // Raw values for side-effects (incremental migration)
    /** Velocidad CAN/OBD resuelta; null significa que no existe una muestra válida. */
    val speed: Int? = null,
    val ambientTemp: Int = -1,
    val lightsMask: Int = -1,
    val doorsMask: Int = -1,
    val rangeKm: Int = CarTelemetryManager.UNKNOWN_INT,
    val rawState: CarTelemetryManager.CarState = CarTelemetryManager.CarState()
)

data class WeatherUiState(
    val tempStr: String = "--°",
    val emoji: String = "❓",
    @get:androidx.annotation.DrawableRes val iconRes: Int = com.ruben.launcherruby.R.drawable.ic_weather_cloudy,
    val staleAlpha: Float = 1f,
    val textoCorto: String = "--",
    val weatherDesc: String = "Sin datos",
    val sourceLabel: String = "--",
    val sourceColor: Int = android.graphics.Color.parseColor("#66FFFFFF"),
    val backgroundColor: Int = android.graphics.Color.parseColor("#CC121212"),
    val cityName: String = "--"
)

data class MusicUiState(
    val tituloMostrable: String = "",
    val subtituloMostrable: String = "",
    val isPlaying: Boolean = false
)

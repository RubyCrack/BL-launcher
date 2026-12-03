package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import com.ruben.launcherruby.hardware.canbus.diagnostics.HvacSetpoint

data class TelemetryUiState(
    val status: LauncherEventBus.TelemetryStatus = LauncherEventBus.TelemetryStatus.UNKNOWN,
    val rpm: Int = 0,
    val rpmText: String = "--",
    val rpmBorderColor: Int = 0x24FFFFFF,
    val boostText: String = "-- bar",
    val requiresWeatherFallback: Boolean = false,
    /** Velocidad CAN/OBD resuelta; null significa que no existe una muestra válida. */
    val speed: Int? = null,
    val ambientTemp: Int = CarTelemetryManager.UNKNOWN_INT,
    val lightsMask: Int = -1,
    val doorsMask: Int = -1,
    val rangeKm: Int = CarTelemetryManager.UNKNOWN_INT,
    val turboBoost: Float = Float.NaN,
    val coolantTemp: Int = CarTelemetryManager.UNKNOWN_INT,
    val engineLoad: Float = Float.NaN,
    val intakeTemp: Int = CarTelemetryManager.UNKNOWN_INT,
    val batteryVoltage: Float = Float.NaN,
    val oilTemp: Int = CarTelemetryManager.UNKNOWN_INT,
    val throttlePosition: Float = Float.NaN,
    val mapPressure: Float = Float.NaN,
    val driverHvacSetpoint: HvacSetpoint? = null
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

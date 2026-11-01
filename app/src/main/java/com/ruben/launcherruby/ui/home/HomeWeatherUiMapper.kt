package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.features.weather.WeatherFormat
import com.ruben.launcherruby.features.weather.WeatherIconResolver
import com.ruben.launcherruby.features.weather.WeatherManager

/** Projects weather data for all dashboards; owns no context, jobs or mutable state. */
object HomeWeatherUiMapper {
    fun map(state: WeatherManager.WeatherState): WeatherUiState {
        val celsius = state.tempCelsius
        val hasReading = celsius != null
        return WeatherUiState(
            tempStr = if (hasReading) "${state.temperatura}°" else "--°",
            emoji = state.emoji,
            iconRes = WeatherIconResolver.iconResDeWeathercode(if (hasReading) state.weathercode else -1),
            staleAlpha = if (state.stale) 0.62f else 1f,
            textoCorto = state.textoCorto,
            weatherDesc = if (hasReading) resolveWeatherDesc(state.weathercode, state.stale) else "Sin datos",
            sourceLabel = if (hasReading) resolveSourceLabel(state) else "--",
            sourceColor = resolveSourceColor(state),
            backgroundColor = celsius?.let(::resolveBackgroundColor) ?: COLOR_WEATHER_BG_NORMAL,
            cityName = state.cityName
        )
    }

    private fun resolveWeatherDesc(weathercode: Int, stale: Boolean): String {
        // Fuente única de verdad del mapeo weathercode→descripción (compartida con el emoji).
        val desc = if (weathercode < 0) "Sin datos del tiempo" else WeatherFormat.condicionDeWeathercode(weathercode).descripcion
        return if (stale) "$desc · guardado" else desc
    }

    private fun resolveSourceLabel(state: WeatherManager.WeatherState): String {
        return when {
            state.fuenteCanbus -> "Vehículo"
            state.stale || state.fromCache -> "Último dato"
            else -> "Tiempo"
        }
    }

    private fun resolveSourceColor(state: WeatherManager.WeatherState): Int {
        return when {
            state.stale || state.fromCache -> COLOR_WEATHER_STALE
            state.fuenteCanbus -> COLOR_WEATHER_CANBUS
            else -> COLOR_WEATHER_NORMAL
        }
    }

    // Umbrales en CELSIUS. Recibe la temperatura canónica en °C (no la de display, que puede
    // venir en °F y dejaba el fondo siempre en "caliente" para usuarios en Fahrenheit).
    private fun resolveBackgroundColor(celsius: Int): Int {
        return when {
            celsius < 15 -> COLOR_WEATHER_BG_COLD
            celsius > 25 -> COLOR_WEATHER_BG_HOT
            else -> COLOR_WEATHER_BG_NORMAL
        }
    }

    private const val COLOR_WEATHER_STALE = 0xFFFFAB40.toInt()
    private const val COLOR_WEATHER_CANBUS = 0xFF4CAF50.toInt()
    private const val COLOR_WEATHER_NORMAL = 0x66FFFFFF
    private const val COLOR_WEATHER_BG_COLD = 0xE00A1A30.toInt()
    private const val COLOR_WEATHER_BG_HOT = 0xE02B1208.toInt()
    private const val COLOR_WEATHER_BG_NORMAL = 0xCC121212.toInt()
}

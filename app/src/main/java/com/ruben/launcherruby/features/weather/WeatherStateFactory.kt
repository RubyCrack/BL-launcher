package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.features.weather.WeatherManager.WeatherState

internal object WeatherStateFactory {
    fun fromApi(
        tempCelsius: Int,
        emoji: String,
        weathercode: Int,
        cityName: String,
        fahrenheit: Boolean,
        nowMs: Long
    ): WeatherState {
        val (displayTemp, displayUnit) = WeatherFormat.aDisplay(tempCelsius, fahrenheit)
        return WeatherState(
            temperatura = displayTemp,
            emoji = emoji,
            textoCorto = WeatherFormat.textoCorto(displayTemp, displayUnit),
            weathercode = weathercode,
            unidad = displayUnit,
            fuenteCanbus = false,
            updatedAtMs = nowMs,
            stale = false,
            fromCache = false,
            cityName = cityName,
            tempCelsius = tempCelsius
        )
    }

    fun fromCanbus(
        tempCelsius: Int,
        base: WeatherState,
        fahrenheit: Boolean
    ): WeatherState = redisplay(base, tempCelsius, fahrenheit).copy(fuenteCanbus = true)

    fun redisplay(
        state: WeatherState,
        tempCelsius: Int,
        fahrenheit: Boolean
    ): WeatherState {
        val (displayTemp, displayUnit) = WeatherFormat.aDisplay(tempCelsius, fahrenheit)
        return state.copy(
            temperatura = displayTemp,
            textoCorto = WeatherFormat.textoCorto(displayTemp, displayUnit),
            unidad = displayUnit,
            tempCelsius = tempCelsius
        )
    }
}

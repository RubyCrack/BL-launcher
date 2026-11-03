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
        val base = WeatherState(
            emoji = emoji,
            weathercode = weathercode,
            updatedAtMs = nowMs,
            cityName = cityName
        )
        return redisplay(base, tempCelsius, fahrenheit)
    }

    fun fromCanbus(
        tempCelsius: Int,
        base: WeatherState,
        fahrenheit: Boolean
    ): WeatherState = redisplay(base, tempCelsius, fahrenheit).copy(fuenteCanbus = true)

    fun fromCache(
        record: WeatherCacheRecord,
        fahrenheit: Boolean,
        stale: Boolean
    ): WeatherState {
        val base = WeatherState(
            emoji = record.emoji,
            weathercode = record.weathercode,
            fuenteCanbus = false,
            updatedAtMs = record.lastFetchMs,
            stale = stale,
            fromCache = true,
            cityName = record.cityName
        )
        return redisplay(base, record.tempCelsius, fahrenheit)
    }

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

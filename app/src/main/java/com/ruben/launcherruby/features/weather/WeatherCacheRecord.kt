package com.ruben.launcherruby.features.weather

internal object WeatherCacheKeys {
    const val LAST_FETCH = "last_weather_fetch"
    const val LAST_ATTEMPT = "last_weather_attempt"
    const val ATTEMPT_LATITUDE = "last_weather_attempt_latitude"
    const val ATTEMPT_LONGITUDE = "last_weather_attempt_longitude"
    const val ATTEMPT_PROFILE = "last_weather_attempt_profile"
    const val TEMP_DISPLAY = "weather_cache_temp"
    const val TEMP_CELSIUS = "weather_cache_temp_celsius"
    const val EMOJI = "weather_cache_emoji"
    const val CODE = "weather_cache_code"
    const val UNIT = "weather_cache_unit"
    const val CITY = "weather_cache_city"
    const val LATITUDE = "weather_cache_latitude"
    const val LONGITUDE = "weather_cache_longitude"
    const val PROFILE = "weather_cache_profile"
}

internal data class WeatherCacheRecord(
    val tempCelsius: Int,
    val savedDisplayTemp: Int,
    val savedDisplayUnit: String,
    val hasCanonicalCelsius: Boolean,
    val emoji: String,
    val weathercode: Int,
    val cityName: String,
    val lastFetchMs: Long,
    val coordinates: WeatherLocationPolicy.Coordinates? = null
) {
    val diagnosticTempText: String
        get() = if (hasCanonicalCelsius) "$tempCelsius°C" else "$savedDisplayTemp$savedDisplayUnit"
}

internal object WeatherCacheDecoder {
    fun decode(values: Map<String, *>): WeatherCacheRecord? {
        val canonicalTemp = values[WeatherCacheKeys.TEMP_CELSIUS] as? Int
        val storedDisplayTemp = values[WeatherCacheKeys.TEMP_DISPLAY] as? Int
        if (canonicalTemp == null && storedDisplayTemp == null) return null

        val displayTemp = storedDisplayTemp ?: 0
        val displayUnit = values[WeatherCacheKeys.UNIT] as? String ?: "°C"
        val celsius = when {
            canonicalTemp != null -> canonicalTemp.toDouble()
            displayUnit == "°F" -> (displayTemp.toDouble() - 32.0) * 5.0 / 9.0
            displayUnit == "°C" -> displayTemp.toDouble()
            else -> return null
        }
        if (!isSupportedWeatherCelsius(celsius)) return null
        val code = values[WeatherCacheKeys.CODE] as? Int ?: -1
        val emoji = when {
            code >= 0 -> WeatherFormat.emojiDeWeathercode(code)
            else -> (values[WeatherCacheKeys.EMOJI] as? String).orEmpty().ifBlank { "☁️" }
        }
        return WeatherCacheRecord(
            tempCelsius = canonicalTemp ?: if (displayUnit == "°F") WeatherFormat.fahrenheitACelsius(displayTemp) else displayTemp,
            savedDisplayTemp = displayTemp,
            savedDisplayUnit = displayUnit,
            hasCanonicalCelsius = canonicalTemp != null,
            emoji = emoji,
            weathercode = code,
            cityName = (values[WeatherCacheKeys.CITY] as? String).orEmpty().trim().ifEmpty { "--" },
            lastFetchMs = values[WeatherCacheKeys.LAST_FETCH] as? Long ?: 0L,
            coordinates = decodeCoordinates(values)
        )
    }

    internal fun decodeCoordinates(
        values: Map<String, *>,
        latKey: String = WeatherCacheKeys.LATITUDE,
        lonKey: String = WeatherCacheKeys.LONGITUDE
    ): WeatherLocationPolicy.Coordinates? {
        val latitude = (values[latKey] as? String)?.toDoubleOrNull() ?: return null
        val longitude = (values[lonKey] as? String)?.toDoubleOrNull() ?: return null
        return WeatherLocationPolicy.Coordinates(latitude, longitude).takeIf { it.isValid() }
    }
}

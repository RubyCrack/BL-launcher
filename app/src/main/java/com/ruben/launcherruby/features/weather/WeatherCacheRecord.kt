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

internal interface WeatherCacheValues {
    fun contains(key: String): Boolean
    fun getInt(key: String, fallback: Int): Int
    fun getLong(key: String, fallback: Long): Long
    fun getString(key: String, fallback: String): String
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
    fun decode(values: WeatherCacheValues): WeatherCacheRecord? {
        val hasCanonical = values.contains(WeatherCacheKeys.TEMP_CELSIUS)
        val hasLegacy = values.contains(WeatherCacheKeys.TEMP_DISPLAY)
        if (!hasCanonical && !hasLegacy) return null

        val displayTemp = values.getInt(WeatherCacheKeys.TEMP_DISPLAY, 0)
        val displayUnit = values.getString(WeatherCacheKeys.UNIT, "°C")
        val celsius = when {
            hasCanonical -> values.getInt(WeatherCacheKeys.TEMP_CELSIUS, 0).toDouble()
            displayUnit == "°F" -> (displayTemp.toDouble() - 32.0) * 5.0 / 9.0
            displayUnit == "°C" -> displayTemp.toDouble()
            else -> return null
        }
        if (!isSupportedWeatherCelsius(celsius)) return null
        val tempCelsius = if (hasCanonical) {
            values.getInt(WeatherCacheKeys.TEMP_CELSIUS, 0)
        } else if (displayUnit == "°F") {
            WeatherFormat.fahrenheitACelsius(displayTemp)
        } else {
            displayTemp
        }
        return WeatherCacheRecord(
            tempCelsius = tempCelsius,
            savedDisplayTemp = displayTemp,
            savedDisplayUnit = displayUnit,
            hasCanonicalCelsius = hasCanonical,
            emoji = values.getString(WeatherCacheKeys.EMOJI, "☁️").ifBlank { "☁️" },
            weathercode = values.getInt(WeatherCacheKeys.CODE, -1),
            cityName = values.getString(WeatherCacheKeys.CITY, "--").trim().ifEmpty { "--" },
            lastFetchMs = values.getLong(WeatherCacheKeys.LAST_FETCH, 0L),
            coordinates = decodeCoordinates(values)
        )
    }

    internal fun decodeCoordinates(
        values: WeatherCacheValues,
        latKey: String = WeatherCacheKeys.LATITUDE,
        lonKey: String = WeatherCacheKeys.LONGITUDE
    ): WeatherLocationPolicy.Coordinates? {
        val latitude = values.getString(latKey, "").toDoubleOrNull() ?: return null
        val longitude = values.getString(lonKey, "").toDoubleOrNull() ?: return null
        return WeatherLocationPolicy.Coordinates(latitude, longitude).takeIf { it.isValid() }
    }
}

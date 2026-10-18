package com.ruben.launcherruby.features.weather

import android.content.SharedPreferences
import androidx.core.content.edit

internal class WeatherCacheStore(private val prefs: SharedPreferences?) {
    fun load(): WeatherCacheRecord? = try {
        prefs?.let { WeatherCacheDecoder.decode(SharedPrefsValues(it)) }
    } catch (_: ClassCastException) {
        null
    }

    fun lastFetchMs(): Long = timestamp(WeatherCacheKeys.LAST_FETCH)

    fun lastAttemptMs(): Long = timestamp(WeatherCacheKeys.LAST_ATTEMPT)

    fun lastAttemptCoordinates(): WeatherLocationPolicy.Coordinates? = try {
        val latitude = prefs?.getString(WeatherCacheKeys.ATTEMPT_LATITUDE, null)?.toDoubleOrNull()
        val longitude = prefs?.getString(WeatherCacheKeys.ATTEMPT_LONGITUDE, null)?.toDoubleOrNull()
        if (latitude == null || longitude == null) null else
            WeatherLocationPolicy.Coordinates(latitude, longitude).takeIf { it.isValid() }
    } catch (_: ClassCastException) {
        null
    }

    private fun timestamp(key: String): Long = try {
        prefs?.getLong(key, 0L) ?: 0L
    } catch (_: ClassCastException) {
        0L
    }

    fun recordAttempt(nowMs: Long, coordinates: WeatherLocationPolicy.Coordinates) {
        prefs?.edit {
            putLong(WeatherCacheKeys.LAST_ATTEMPT, nowMs)
            putString(WeatherCacheKeys.ATTEMPT_LATITUDE, coordinates.latitude.toString())
            putString(WeatherCacheKeys.ATTEMPT_LONGITUDE, coordinates.longitude.toString())
        }
    }

    fun saveSuccess(state: WeatherManager.WeatherState, coordinates: WeatherLocationPolicy.Coordinates) {
        prefs?.edit {
            putLong(WeatherCacheKeys.LAST_FETCH, state.updatedAtMs)
            putLong(WeatherCacheKeys.LAST_ATTEMPT, state.updatedAtMs)
            putInt(WeatherCacheKeys.TEMP_DISPLAY, state.temperatura)
            putInt(WeatherCacheKeys.TEMP_CELSIUS, requireNotNull(state.tempCelsius))
            putString(WeatherCacheKeys.EMOJI, state.emoji)
            putInt(WeatherCacheKeys.CODE, state.weathercode)
            putString(WeatherCacheKeys.UNIT, state.unidad)
            putString(WeatherCacheKeys.CITY, state.cityName)
            putString(WeatherCacheKeys.LATITUDE, coordinates.latitude.toString())
            putString(WeatherCacheKeys.LONGITUDE, coordinates.longitude.toString())
        }
    }

    /** City enrichment must not refresh the age, units or temperature of the cached reading. */
    fun saveCity(cityName: String) {
        prefs?.edit { putString(WeatherCacheKeys.CITY, cityName) }
    }

    private class SharedPrefsValues(private val prefs: SharedPreferences) : WeatherCacheValues {
        override fun contains(key: String): Boolean = prefs.contains(key)
        override fun getInt(key: String, fallback: Int): Int = prefs.getInt(key, fallback)
        override fun getLong(key: String, fallback: Long): Long = prefs.getLong(key, fallback)
        override fun getString(key: String, fallback: String): String =
            prefs.getString(key, fallback) ?: fallback
    }
}

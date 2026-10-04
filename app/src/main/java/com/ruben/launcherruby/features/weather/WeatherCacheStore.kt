package com.ruben.launcherruby.features.weather

import android.content.SharedPreferences
import androidx.core.content.edit

internal class WeatherCacheStore(private val prefs: SharedPreferences?) {
    fun load(): WeatherCacheRecord? = prefs?.let { WeatherCacheDecoder.decode(SharedPrefsValues(it)) }

    fun lastFetchMs(): Long = prefs?.getLong(WeatherCacheKeys.LAST_FETCH, 0L) ?: 0L

    fun lastAttemptMs(): Long = prefs?.getLong(WeatherCacheKeys.LAST_ATTEMPT, 0L) ?: 0L

    fun recordAttempt(nowMs: Long) {
        prefs?.edit { putLong(WeatherCacheKeys.LAST_ATTEMPT, nowMs) }
    }

    fun saveSuccess(nowMs: Long, tempCelsius: Int, state: WeatherManager.WeatherState) {
        prefs?.edit {
            putLong(WeatherCacheKeys.LAST_FETCH, nowMs)
            putLong(WeatherCacheKeys.LAST_ATTEMPT, nowMs)
            putInt(WeatherCacheKeys.TEMP_DISPLAY, state.temperatura)
            putInt(WeatherCacheKeys.TEMP_CELSIUS, tempCelsius)
            putString(WeatherCacheKeys.EMOJI, state.emoji)
            putString(WeatherCacheKeys.TEXT, state.textoCorto)
            putInt(WeatherCacheKeys.CODE, state.weathercode)
            putString(WeatherCacheKeys.UNIT, state.unidad)
            putString(WeatherCacheKeys.CITY, state.cityName)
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

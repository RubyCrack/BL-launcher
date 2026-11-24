package com.ruben.launcherruby.features.weather

import android.content.SharedPreferences
import androidx.core.content.edit

internal class WeatherCacheStore(private val prefs: SharedPreferences?) {
    fun load(expectedProfile: String? = null): WeatherCacheRecord? {
        val store = prefs ?: return null
        if (!matchesProfile(store, WeatherCacheKeys.PROFILE, expectedProfile)) return null
        return WeatherCacheDecoder.decode(SharedPrefsValues(store))
    }

    fun lastFetchMs(expectedProfile: String? = null): Long {
        val store = prefs ?: return 0L
        if (!matchesProfile(store, WeatherCacheKeys.PROFILE, expectedProfile)) return 0L
        return timestamp(store, WeatherCacheKeys.LAST_FETCH)
    }

    fun lastAttemptMs(expectedProfile: String? = null): Long {
        val store = prefs ?: return 0L
        if (!matchesProfile(store, WeatherCacheKeys.ATTEMPT_PROFILE, expectedProfile)) return 0L
        return timestamp(store, WeatherCacheKeys.LAST_ATTEMPT)
    }

    fun lastAttemptCoordinates(expectedProfile: String? = null): WeatherLocationPolicy.Coordinates? {
        val store = prefs ?: return null
        if (!matchesProfile(store, WeatherCacheKeys.ATTEMPT_PROFILE, expectedProfile)) return null
        return decodeCoordinates(
            SharedPrefsValues(store),
            WeatherCacheKeys.ATTEMPT_LATITUDE,
            WeatherCacheKeys.ATTEMPT_LONGITUDE
        )
    }

    private fun timestamp(store: SharedPreferences, key: String): Long = try {
        store.getLong(key, 0L)
    } catch (_: ClassCastException) {
        0L
    }

    fun recordAttempt(
        nowMs: Long,
        coordinates: WeatherLocationPolicy.Coordinates,
        profileId: String? = null
    ) {
        prefs?.edit {
            putLong(WeatherCacheKeys.LAST_ATTEMPT, nowMs)
            putString(WeatherCacheKeys.ATTEMPT_LATITUDE, coordinates.latitude.toString())
            putString(WeatherCacheKeys.ATTEMPT_LONGITUDE, coordinates.longitude.toString())
            if (profileId != null) putString(WeatherCacheKeys.ATTEMPT_PROFILE, profileId)
        }
    }

    fun saveSuccess(
        state: WeatherManager.WeatherState,
        coordinates: WeatherLocationPolicy.Coordinates,
        profileId: String? = null
    ) {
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
            if (profileId != null) {
                putString(WeatherCacheKeys.PROFILE, profileId)
                putString(WeatherCacheKeys.ATTEMPT_PROFILE, profileId)
            }
        }
    }

    /** City enrichment must not refresh the age, units or temperature of the cached reading. */
    fun saveCity(
        cityName: String,
        expectedCoordinates: WeatherLocationPolicy.Coordinates? = null,
        expectedProfile: String? = null
    ) {
        val store = prefs ?: return
        if (!matchesProfile(store, WeatherCacheKeys.PROFILE, expectedProfile)) return
        if (expectedCoordinates != null) {
            val storedCoordinates = decodeCoordinates(
                SharedPrefsValues(store),
                WeatherCacheKeys.LATITUDE,
                WeatherCacheKeys.LONGITUDE
            )
            if (storedCoordinates != null && storedCoordinates != expectedCoordinates) return
        }
        store.edit { putString(WeatherCacheKeys.CITY, cityName) }
    }

    private fun matchesProfile(
        store: SharedPreferences,
        key: String,
        expectedProfile: String?
    ): Boolean {
        if (expectedProfile == null) return true
        val storedProfile = safeString(store, key)
        return storedProfile == null || storedProfile == expectedProfile
    }

    private fun safeString(store: SharedPreferences, key: String): String? = try {
        store.getString(key, null)
    } catch (_: ClassCastException) {
        null
    }

    private fun decodeCoordinates(
        values: WeatherCacheValues,
        latKey: String,
        lonKey: String
    ): WeatherLocationPolicy.Coordinates? {
        val latitude = values.getString(latKey, "").toDoubleOrNull() ?: return null
        val longitude = values.getString(lonKey, "").toDoubleOrNull() ?: return null
        return WeatherLocationPolicy.Coordinates(latitude, longitude).takeIf { it.isValid() }
    }

    private class SharedPrefsValues(private val prefs: SharedPreferences) : WeatherCacheValues {
        override fun contains(key: String): Boolean {
            if (!prefs.contains(key)) return false
            return when (key) {
                WeatherCacheKeys.TEMP_CELSIUS, WeatherCacheKeys.TEMP_DISPLAY -> try {
                    prefs.getInt(key, 0)
                    true
                } catch (_: ClassCastException) {
                    false
                }
                else -> true
            }
        }

        override fun getInt(key: String, fallback: Int): Int = try {
            prefs.getInt(key, fallback)
        } catch (_: ClassCastException) {
            fallback
        }

        override fun getLong(key: String, fallback: Long): Long = try {
            prefs.getLong(key, fallback)
        } catch (_: ClassCastException) {
            fallback
        }

        override fun getString(key: String, fallback: String): String = try {
            prefs.getString(key, fallback) ?: fallback
        } catch (_: ClassCastException) {
            fallback
        }
    }
}

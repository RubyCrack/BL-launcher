package com.ruben.launcherruby.features.weather

import android.content.SharedPreferences
import androidx.core.content.edit

internal class WeatherCacheStore(private val prefs: SharedPreferences?) {
    private val storeLock = Any()

    data class Snapshot(
        val reading: WeatherCacheRecord?,
        val lastAttemptMs: Long,
        val lastAttemptCoordinates: WeatherLocationPolicy.Coordinates?
    )

    fun load(expectedProfile: String? = null): WeatherCacheRecord? =
        snapshot(expectedProfile).reading

    fun snapshot(expectedProfile: String? = null): Snapshot {
        // SharedPreferences copies the full record under its internal lock.
        val values = prefs?.all.orEmpty()
        val reading = if (values.matchesProfile(WeatherCacheKeys.PROFILE, expectedProfile)) {
            WeatherCacheDecoder.decode(values)
        } else null
        val attemptKey = if (values.containsKey(WeatherCacheKeys.ATTEMPT_PROFILE)) {
            WeatherCacheKeys.ATTEMPT_PROFILE
        } else {
            WeatherCacheKeys.PROFILE
        }
        val attempt = values.takeIf { it.matchesProfile(attemptKey, expectedProfile) }
        return Snapshot(
            reading = reading,
            lastAttemptMs = attempt?.get(WeatherCacheKeys.LAST_ATTEMPT) as? Long ?: 0L,
            lastAttemptCoordinates = attempt?.let {
                WeatherCacheDecoder.decodeCoordinates(it, WeatherCacheKeys.ATTEMPT_LATITUDE, WeatherCacheKeys.ATTEMPT_LONGITUDE)
            }
        )
    }

    fun recordAttempt(
        nowMs: Long,
        coordinates: WeatherLocationPolicy.Coordinates,
        profileId: String
    ) {
        val store = prefs ?: return
        synchronized(storeLock) {
            store.edit {
                putAttempt(nowMs, coordinates, profileId)
            }
        }
    }

    fun saveSuccess(
        state: WeatherManager.WeatherState,
        coordinates: WeatherLocationPolicy.Coordinates,
        profileId: String
    ) {
        val store = prefs ?: return
        synchronized(storeLock) {
            store.edit {
                putLong(WeatherCacheKeys.LAST_FETCH, state.updatedAtMs)
                putInt(WeatherCacheKeys.TEMP_DISPLAY, state.temperatura)
                putInt(WeatherCacheKeys.TEMP_CELSIUS, requireNotNull(state.tempCelsius))
                putString(WeatherCacheKeys.EMOJI, state.emoji)
                putInt(WeatherCacheKeys.CODE, state.weathercode)
                putString(WeatherCacheKeys.UNIT, state.unidad)
                putString(WeatherCacheKeys.CITY, state.cityName)
                putString(WeatherCacheKeys.LATITUDE, coordinates.latitude.toString())
                putString(WeatherCacheKeys.LONGITUDE, coordinates.longitude.toString())
                putString(WeatherCacheKeys.PROFILE, profileId)
                putAttempt(state.updatedAtMs, coordinates, profileId)
            }
        }
    }

    private fun SharedPreferences.Editor.putAttempt(
        nowMs: Long,
        coordinates: WeatherLocationPolicy.Coordinates,
        profileId: String
    ) {
        putLong(WeatherCacheKeys.LAST_ATTEMPT, nowMs)
        putString(WeatherCacheKeys.ATTEMPT_LATITUDE, coordinates.latitude.toString())
        putString(WeatherCacheKeys.ATTEMPT_LONGITUDE, coordinates.longitude.toString())
        putString(WeatherCacheKeys.ATTEMPT_PROFILE, profileId)
    }

    /** City enrichment must not refresh the age, units or temperature of the cached reading. */
    fun saveCity(
        cityName: String,
        expectedCoordinates: WeatherLocationPolicy.Coordinates,
        expectedProfile: String
    ) {
        val store = prefs ?: return
        synchronized(storeLock) {
            val values = store.all
            if (!values.matchesProfile(WeatherCacheKeys.PROFILE, expectedProfile) ||
                WeatherCacheDecoder.decodeCoordinates(values) != expectedCoordinates
            ) return
            store.edit {
                putString(WeatherCacheKeys.CITY, cityName)
                if (!values.containsKey(WeatherCacheKeys.PROFILE)) {
                    putString(WeatherCacheKeys.PROFILE, expectedProfile)
                }
            }
        }
    }

    private fun Map<String, *>.matchesProfile(key: String, expectedProfile: String?): Boolean =
        expectedProfile == null || !containsKey(key) || this[key] == expectedProfile
}

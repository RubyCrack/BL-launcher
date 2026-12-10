package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.features.weather.WeatherManager.WeatherState

/**
 * Pure reducer for the retained weather sources and their visible projection.
 *
 * [WeatherManager] remains responsible for Android, I/O and publication. This object only
 * describes how API, CAN, cache and display-unit events transform the in-memory weather state.
 */
internal object WeatherStateReducer {
    data class State(
        val visibleState: WeatherState = WeatherState(),
        val apiState: WeatherState? = null,
        val canbusTemperatureCelsius: Int? = null,
        val fahrenheit: Boolean = false,
        val apiGeneration: Long = 0L,
        val locationMismatch: Boolean = false
    )

    sealed class Event {
        data class ApiUpdate(val state: WeatherState) : Event()

        data class CanbusUpdate(val temperatureCelsius: Int?) : Event()

        /** Enriches only the reading that initiated the geocoder request. */
        data class CityResolved(val apiGeneration: Long, val cityName: String) : Event()

        data class UnitChanged(val fahrenheit: Boolean) : Event()

        /** Clears the previous profile's API/cache baseline while preserving physical CAN temp. */
        data class ProfileChanged(
            val fahrenheit: Boolean,
            val cachedState: WeatherState? = null,
            val locationMismatch: Boolean = false
        ) : Event()

        data object MarkStale : Event()

        data class LocationMismatchChanged(val mismatch: Boolean) : Event()

        /** Initial disk state. It fills an empty API baseline without replacing live data. */
        data class InitialCacheRestored(val state: WeatherState, val locationMismatch: Boolean = false) : Event()

        /** Offline cache is a retained API baseline, independent of the display unit. */
        data class OfflineCacheRestored(val state: WeatherState) : Event()
    }

    fun reduce(previous: State, event: Event): State {
        val next = when (event) {
            is Event.ApiUpdate -> reduceApi(previous, event)
            is Event.CanbusUpdate -> reduceCanbus(previous, event.temperatureCelsius)
            is Event.CityResolved -> reduceCity(previous, event)
            is Event.UnitChanged -> reduceUnit(previous, event.fahrenheit)
            is Event.ProfileChanged -> reduceProfileChanged(previous, event)
            Event.MarkStale -> if (previous.visibleState.tempCelsius == null) previous else previous.copy(
                visibleState = previous.visibleState.copy(stale = true, fromCache = true),
                apiState = previous.apiState?.copy(stale = true, fromCache = true)
            )
            is Event.LocationMismatchChanged -> previous.copy(locationMismatch = event.mismatch)
            is Event.InitialCacheRestored -> reduceInitialCache(previous, event)
            is Event.OfflineCacheRestored -> reduceOfflineCache(previous, event.state)
        }
        val api = next.apiState ?: return next
        val visible = next.visibleState
        val stale = api.stale || next.locationMismatch
        val fromCache = api.fromCache || next.locationMismatch
        return if (visible.stale == stale && visible.fromCache == fromCache) next
        else next.copy(visibleState = visible.copy(stale = stale, fromCache = fromCache))
    }

    private fun reduceApi(previous: State, event: Event.ApiUpdate): State {
        val tempCelsius = event.state.tempCelsius ?: return previous
        val api = WeatherStateFactory.redisplay(event.state, tempCelsius, previous.fahrenheit)
        return previous.copy(
            visibleState = projectVisible(api, previous.canbusTemperatureCelsius, previous.fahrenheit),
            apiState = api,
            apiGeneration = previous.apiGeneration + 1L,
            locationMismatch = false
        )
    }

    private fun reduceCity(previous: State, event: Event.CityResolved): State {
        val api = previous.apiState ?: return previous
        if (previous.apiGeneration != event.apiGeneration) return previous
        return previous.copy(
            apiState = api.copy(cityName = event.cityName),
            visibleState = previous.visibleState.copy(cityName = event.cityName)
        )
    }

    private fun reduceCanbus(previous: State, temperatureCelsius: Int?): State {
        if (previous.canbusTemperatureCelsius == temperatureCelsius) return previous
        val visible = if (temperatureCelsius == null) {
            previous.apiState ?: previous.visibleState.let {
                // Retaining a CAN value must not claim the source is still live.
                if (it.tempCelsius == null) it else it.copy(
                    fuenteCanbus = false,
                    stale = true,
                    fromCache = true
                )
            }
        } else {
            projectVisible(previous.apiState, temperatureCelsius, previous.fahrenheit)
        }

        return previous.copy(
            visibleState = visible,
            canbusTemperatureCelsius = temperatureCelsius
        )
    }

    private fun reduceUnit(previous: State, fahrenheit: Boolean): State {
        val apiState = previous.apiState?.tempCelsius?.let { apiTemperature ->
            WeatherStateFactory.redisplay(
                state = previous.apiState,
                tempCelsius = apiTemperature,
                fahrenheit = fahrenheit
            )
        } ?: previous.apiState

        val visible = projectVisible(
            apiState = apiState,
            canbusTemperatureCelsius = previous.canbusTemperatureCelsius,
            fahrenheit = fahrenheit,
            fallback = previous.visibleState
        )

        return previous.copy(
            visibleState = visible,
            apiState = apiState,
            fahrenheit = fahrenheit
        )
    }

    private fun reduceProfileChanged(previous: State, event: Event.ProfileChanged): State {
        val cached = event.cachedState?.tempCelsius?.let {
            WeatherStateFactory.redisplay(event.cachedState, it, event.fahrenheit)
        }
        return previous.copy(
            visibleState = projectVisible(cached, previous.canbusTemperatureCelsius, event.fahrenheit),
            apiState = cached,
            fahrenheit = event.fahrenheit,
            apiGeneration = previous.apiGeneration + 1L,
            locationMismatch = event.locationMismatch
        )
    }

    private fun reduceInitialCache(
        previous: State,
        event: Event.InitialCacheRestored
    ): State {
        // A newer API state wins. The cache may still be read by the manager, but it must not
        // overwrite a live response or its active CAN projection.
        if (previous.apiState != null) return previous
        val tempCelsius = event.state.tempCelsius ?: return previous

        val cache = WeatherStateFactory.redisplay(event.state, tempCelsius, previous.fahrenheit)
        return previous.copy(
            visibleState = projectVisible(cache, previous.canbusTemperatureCelsius, previous.fahrenheit),
            apiState = cache,
            locationMismatch = event.locationMismatch
        )
    }

    private fun reduceOfflineCache(previous: State, state: WeatherState): State {
        if (previous.apiState != null) return previous
        if (state.tempCelsius == null) return previous
        return reduceInitialCache(previous, Event.InitialCacheRestored(state, previous.locationMismatch))
    }

    private fun projectVisible(
        apiState: WeatherState?,
        canbusTemperatureCelsius: Int?,
        fahrenheit: Boolean,
        fallback: WeatherState = WeatherState()
    ): WeatherState = when {
        canbusTemperatureCelsius != null -> WeatherStateFactory.fromCanbus(
            tempCelsius = canbusTemperatureCelsius,
            base = apiState ?: fallback,
            fahrenheit = fahrenheit
        )
        apiState != null -> apiState
        else -> fallback.tempCelsius?.let {
            WeatherStateFactory.redisplay(fallback, it, fahrenheit)
        } ?: fallback
    }
}

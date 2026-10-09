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
        val apiTemperatureCelsius: Int? = null,
        val canbusTemperatureCelsius: Int? = null,
        val fahrenheit: Boolean = false,
        val apiGeneration: Long = 0L
    )

    sealed class Event {
        data class ApiUpdate(
            val temperatureCelsius: Int,
            val state: WeatherState
        ) : Event()

        data class CanbusUpdate(val temperatureCelsius: Int?) : Event()

        /** Enriches only the reading that initiated the geocoder request. */
        data class CityResolved(val apiGeneration: Long, val cityName: String) : Event()

        data class UnitChanged(val fahrenheit: Boolean) : Event()

        data object MarkStale : Event()

        /** Initial disk state. It fills an empty API baseline without replacing live data. */
        data class InitialCacheRestored(
            val temperatureCelsius: Int,
            val state: WeatherState
        ) : Event()

        /** Offline cache is a retained API baseline, independent of the display unit. */
        data class OfflineCacheRestored(val state: WeatherState) : Event()
    }

    fun reduce(previous: State, event: Event): State = when (event) {
        is Event.ApiUpdate -> reduceApi(previous, event)
        is Event.CanbusUpdate -> reduceCanbus(previous, event.temperatureCelsius)
        is Event.CityResolved -> reduceCity(previous, event)
        is Event.UnitChanged -> reduceUnit(previous, event.fahrenheit)
        Event.MarkStale -> previous.copy(
            visibleState = previous.visibleState.copy(stale = true, fromCache = true),
            apiState = previous.apiState?.copy(stale = true, fromCache = true)
        )
        is Event.InitialCacheRestored -> reduceInitialCache(previous, event)
        is Event.OfflineCacheRestored -> reduceOfflineCache(previous, event.state)
    }

    private fun reduceApi(previous: State, event: Event.ApiUpdate): State {
        val api = WeatherStateFactory.redisplay(event.state, event.temperatureCelsius, previous.fahrenheit)
        val visible = previous.canbusTemperatureCelsius?.let { canbusTemperature ->
            WeatherStateFactory.fromCanbus(
                tempCelsius = canbusTemperature,
                base = api,
                fahrenheit = previous.fahrenheit
            )
        } ?: api

        return previous.copy(
            visibleState = visible,
            apiState = api,
            apiTemperatureCelsius = event.temperatureCelsius,
            apiGeneration = previous.apiGeneration + 1L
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
        val visible = if (temperatureCelsius == null) {
            previous.apiState ?: previous.visibleState.let {
                // Retaining a CAN value must not claim the source is still live.
                if (it.tempCelsius == null) it else it.copy(stale = true, fromCache = true)
            }
        } else {
            WeatherStateFactory.fromCanbus(
                tempCelsius = temperatureCelsius,
                base = previous.apiState ?: WeatherState(),
                fahrenheit = previous.fahrenheit
            )
        }

        return previous.copy(
            visibleState = visible,
            canbusTemperatureCelsius = temperatureCelsius
        )
    }

    private fun reduceUnit(previous: State, fahrenheit: Boolean): State {
        val apiState = previous.apiTemperatureCelsius?.let { apiTemperature ->
            WeatherStateFactory.redisplay(
                state = previous.apiState ?: WeatherState(),
                tempCelsius = apiTemperature,
                fahrenheit = fahrenheit
            )
        } ?: previous.apiState

        val visible = when {
            previous.canbusTemperatureCelsius != null -> WeatherStateFactory.fromCanbus(
                tempCelsius = previous.canbusTemperatureCelsius,
                base = apiState ?: previous.visibleState,
                fahrenheit = fahrenheit
            )
            apiState != null -> apiState
            else -> previous.visibleState.tempCelsius?.let {
                WeatherStateFactory.redisplay(previous.visibleState, it, fahrenheit)
            } ?: previous.visibleState
        }

        return previous.copy(
            visibleState = visible,
            apiState = apiState,
            fahrenheit = fahrenheit
        )
    }

    private fun reduceInitialCache(
        previous: State,
        event: Event.InitialCacheRestored
    ): State {
        // A newer API state wins. The cache may still be read by the manager, but it must not
        // overwrite a live response or its active CAN projection.
        if (previous.apiState != null) return previous

        val cache = WeatherStateFactory.redisplay(event.state, event.temperatureCelsius, previous.fahrenheit)
        val visible = previous.canbusTemperatureCelsius?.let {
            WeatherStateFactory.fromCanbus(
                tempCelsius = it,
                base = cache,
                fahrenheit = previous.fahrenheit
            )
        } ?: cache

        return previous.copy(
            visibleState = visible,
            apiState = cache,
            apiTemperatureCelsius = event.temperatureCelsius
        )
    }

    private fun reduceOfflineCache(previous: State, state: WeatherState): State {
        if (previous.visibleState.tempCelsius != null) return previous
        return reduceInitialCache(previous, Event.InitialCacheRestored(
            state.tempCelsius ?: return previous, state
        ))
    }
}

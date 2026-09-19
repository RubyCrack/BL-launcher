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
        val fahrenheit: Boolean = false
    )

    sealed class Event {
        data class ApiUpdate(
            val temperatureCelsius: Int,
            val state: WeatherState
        ) : Event()

        data class CanbusUpdate(val temperatureCelsius: Int?) : Event()

        data class UnitChanged(val fahrenheit: Boolean) : Event()

        /** Initial disk state. It fills an empty API baseline without replacing live data. */
        data class InitialCacheRestored(
            val temperatureCelsius: Int,
            val state: WeatherState
        ) : Event()

        /** Offline rescue intentionally remains display-only, matching the previous behavior. */
        data class OfflineCacheRestored(val state: WeatherState) : Event()
    }

    fun reduce(previous: State, event: Event): State = when (event) {
        is Event.ApiUpdate -> reduceApi(previous, event)
        is Event.CanbusUpdate -> reduceCanbus(previous, event.temperatureCelsius)
        is Event.UnitChanged -> reduceUnit(previous, event.fahrenheit)
        is Event.InitialCacheRestored -> reduceInitialCache(previous, event)
        is Event.OfflineCacheRestored -> reduceOfflineCache(previous, event.state)
    }

    private fun reduceApi(previous: State, event: Event.ApiUpdate): State {
        val visible = previous.canbusTemperatureCelsius?.let { canbusTemperature ->
            WeatherStateFactory.fromCanbus(
                tempCelsius = canbusTemperature,
                base = event.state,
                fahrenheit = previous.fahrenheit
            )
        } ?: event.state

        return previous.copy(
            visibleState = visible,
            apiState = event.state,
            apiTemperatureCelsius = event.temperatureCelsius
        )
    }

    private fun reduceCanbus(previous: State, temperatureCelsius: Int?): State {
        val visible = if (temperatureCelsius == null) {
            // If no API baseline exists, preserve the current display. This is the old
            // offline-cache/CAN behavior: losing CAN cannot invent an API fallback.
            previous.apiState ?: previous.visibleState
        } else {
            WeatherStateFactory.fromCanbus(
                tempCelsius = temperatureCelsius,
                base = previous.apiState ?: previous.visibleState,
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
            else -> previous.visibleState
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

        val visible = when {
            previous.canbusTemperatureCelsius != null -> WeatherStateFactory.fromCanbus(
                tempCelsius = previous.canbusTemperatureCelsius,
                base = event.state,
                fahrenheit = previous.fahrenheit
            )
            previous.visibleState == WeatherState() -> event.state
            else -> previous.visibleState
        }

        return previous.copy(
            visibleState = visible,
            apiState = event.state,
            apiTemperatureCelsius = event.temperatureCelsius
        )
    }

    private fun reduceOfflineCache(previous: State, state: WeatherState): State {
        if (previous.visibleState != WeatherState()) return previous
        return previous.copy(visibleState = state.copy(textoCorto = "Offline"))
    }
}

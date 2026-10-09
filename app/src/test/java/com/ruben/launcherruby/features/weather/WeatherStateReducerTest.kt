package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.features.weather.WeatherManager.WeatherState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherStateReducerTest {
    @Test
    fun staleApiRemainsStaleAcrossUnitsCanAndCityUntilNewApiArrives() {
        val api = reduce(WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(20, apiState(20, "Madrid")))
        val stale = reduce(api, WeatherStateReducer.Event.MarkStale)
        val can = reduce(stale, WeatherStateReducer.Event.CanbusUpdate(30))
        val units = reduce(can, WeatherStateReducer.Event.UnitChanged(true))
        val city = reduce(units, WeatherStateReducer.Event.CityResolved(api.apiGeneration, "León"))
        assertEquals(86, city.visibleState.temperatura)
        assertTrue(city.visibleState.stale)
        assertTrue(city.visibleState.fromCache)
        val fallback = reduce(city, WeatherStateReducer.Event.CanbusUpdate(null))
        assertEquals(68, fallback.visibleState.temperatura)
        assertTrue(fallback.visibleState.stale)
        assertTrue(fallback.visibleState.fromCache)
        val fresh = reduce(fallback, WeatherStateReducer.Event.ApiUpdate(21, apiState(21, "León")))
        assertFalse(fresh.visibleState.stale)
        assertFalse(fresh.visibleState.fromCache)
    }

    @Test
    fun apiWithoutCanbusBecomesTheVisibleState() {
        val reduced = WeatherStateReducer.reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(
                temperatureCelsius = 20,
                state = apiState(tempCelsius = 20, cityName = "Madrid")
            )
        )

        assertEquals(20, reduced.visibleState.temperatura)
        assertEquals(20, reduced.visibleState.tempCelsius)
        assertEquals("Madrid", reduced.visibleState.cityName)
        assertFalse(reduced.visibleState.fuenteCanbus)
        assertEquals(20, reduced.apiTemperatureCelsius)
    }

    @Test
    fun apiUpdateUnderCanbusRefreshesMetadataWithoutReplacingTemperature() {
        val withCanbus = reduce(
            reduce(
                WeatherStateReducer.State(),
                WeatherStateReducer.Event.ApiUpdate(
                    temperatureCelsius = 18,
                    state = apiState(tempCelsius = 18, cityName = "Madrid", weathercode = 1)
                )
            ),
            WeatherStateReducer.Event.CanbusUpdate(25)
        )

        val refreshed = WeatherStateReducer.reduce(
            withCanbus,
            WeatherStateReducer.Event.ApiUpdate(
                temperatureCelsius = 19,
                state = apiState(tempCelsius = 19, cityName = "Leon", weathercode = 63)
            )
        )

        assertEquals(25, refreshed.visibleState.temperatura)
        assertEquals(25, refreshed.visibleState.tempCelsius)
        assertTrue(refreshed.visibleState.fuenteCanbus)
        assertEquals("Leon", refreshed.visibleState.cityName)
        assertEquals(63, refreshed.visibleState.weathercode)
        assertEquals(19, refreshed.apiTemperatureCelsius)
    }

    @Test
    fun losingCanbusRestoresTheLatestApiState() {
        val api = reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(
                temperatureCelsius = 18,
                state = apiState(tempCelsius = 18, cityName = "Madrid")
            )
        )
        val withCanbus = reduce(api, WeatherStateReducer.Event.CanbusUpdate(25))
        val restored = reduce(withCanbus, WeatherStateReducer.Event.CanbusUpdate(null))

        assertEquals(api.apiState, restored.visibleState)
        assertFalse(restored.visibleState.fuenteCanbus)
        assertEquals(18, restored.visibleState.tempCelsius)
        assertEquals(null, restored.canbusTemperatureCelsius)
    }

    @Test
    fun unitChangeRebuildsRetainedApiAndActiveCanbusFromCelsius() {
        val api = reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(
                temperatureCelsius = 20,
                state = apiState(tempCelsius = 20, cityName = "Madrid")
            )
        )
        val withCanbus = reduce(api, WeatherStateReducer.Event.CanbusUpdate(25))
        val fahrenheit = reduce(withCanbus, WeatherStateReducer.Event.UnitChanged(fahrenheit = true))

        assertEquals(77, fahrenheit.visibleState.temperatura)
        assertEquals("77°F", fahrenheit.visibleState.textoCorto)
        assertEquals(25, fahrenheit.visibleState.tempCelsius)
        assertTrue(fahrenheit.visibleState.fuenteCanbus)
        assertEquals(68, fahrenheit.apiState?.temperatura)
        assertEquals("68°F", fahrenheit.apiState?.textoCorto)
        assertEquals(20, fahrenheit.apiTemperatureCelsius)
        assertEquals(25, fahrenheit.canbusTemperatureCelsius)
    }

    @Test
    fun initialCacheDoesNotOverwriteLiveApiOrCanbusState() {
        val liveApi = reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(
                temperatureCelsius = 21,
                state = apiState(tempCelsius = 21, cityName = "Toledo", weathercode = 2)
            )
        )
        val liveCanbus = reduce(liveApi, WeatherStateReducer.Event.CanbusUpdate(27))

        val restored = WeatherStateReducer.reduce(
            liveCanbus,
            WeatherStateReducer.Event.InitialCacheRestored(
                temperatureCelsius = 5,
                state = apiState(tempCelsius = 5, cityName = "Old cache", weathercode = 65)
            )
        )

        assertEquals(liveCanbus, restored)
        assertEquals("Toledo", restored.visibleState.cityName)
        assertEquals(27, restored.visibleState.tempCelsius)
    }

    @Test
    fun initialCacheFillsEmptyApiBaseline() {
        val restored = WeatherStateReducer.reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.InitialCacheRestored(
                temperatureCelsius = 16,
                state = apiState(tempCelsius = 16, cityName = "Madrid")
            )
        )

        assertEquals(16, restored.visibleState.tempCelsius)
        assertEquals("Madrid", restored.visibleState.cityName)
        assertEquals(16, restored.apiTemperatureCelsius)
        assertEquals(restored.visibleState, restored.apiState)
    }

    @Test
    fun duplicateCanbusSampleProducesNoReducerChange() {
        val api = reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(
                temperatureCelsius = 18,
                state = apiState(tempCelsius = 18, cityName = "Madrid")
            )
        )
        val withCanbus = reduce(api, WeatherStateReducer.Event.CanbusUpdate(25))
        val duplicate = WeatherStateReducer.reduce(
            withCanbus,
            WeatherStateReducer.Event.CanbusUpdate(25)
        )

        assertEquals(withCanbus, duplicate)
    }

    private fun reduce(
        state: WeatherStateReducer.State,
        event: WeatherStateReducer.Event
    ): WeatherStateReducer.State = WeatherStateReducer.reduce(state, event)

    private fun apiState(
        tempCelsius: Int,
        cityName: String,
        weathercode: Int = 0
    ): WeatherState = WeatherStateFactory.fromApi(
        tempCelsius = tempCelsius,
        emoji = WeatherFormat.emojiDeWeathercode(weathercode),
        weathercode = weathercode,
        cityName = cityName,
        fahrenheit = false,
        nowMs = tempCelsius.toLong()
    )
}

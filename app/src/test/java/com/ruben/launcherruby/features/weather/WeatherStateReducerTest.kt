package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.features.weather.WeatherManager.WeatherState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test

class WeatherStateReducerTest {
    @Test fun lostCanWithoutApiRetainsOnlyAStaleReadingAndConvertsItsUnit() {
        val can = reduce(WeatherStateReducer.State(), WeatherStateReducer.Event.CanbusUpdate(25))
        val lost = reduce(can, WeatherStateReducer.Event.CanbusUpdate(null))
        assertFalse(lost.visibleState.fuenteCanbus)
        assertTrue(lost.visibleState.stale)
        assertTrue(lost.visibleState.fromCache)
        assertEquals(null, lost.apiState)
        assertEquals(null, lost.canbusTemperatureCelsius)
        val units = reduce(lost, WeatherStateReducer.Event.UnitChanged(true))
        assertEquals("77°F", units.visibleState.textoCorto)
        assertTrue(units.visibleState.stale)
        val fresh = reduce(units, WeatherStateReducer.Event.CanbusUpdate(26))
        assertEquals("78°F", fresh.visibleState.textoCorto)
        assertFalse(fresh.visibleState.stale)
        assertFalse(fresh.visibleState.fromCache)
    }

    @Test fun missingCanWithoutAnyReadingDoesNotCreateACache() {
        val empty = WeatherStateReducer.State()
        assertEquals(empty, reduce(empty, WeatherStateReducer.Event.CanbusUpdate(null)))
    }

    @Test fun offlineCacheRemainsTheApiFallbackAcrossCanLossAndUnitChange() {
        val cached = apiState(20, "Madrid").copy(stale = true, fromCache = true)
        val offline = reduce(WeatherStateReducer.State(), WeatherStateReducer.Event.OfflineCacheRestored(cached))
        val can = reduce(offline, WeatherStateReducer.Event.CanbusUpdate(25))
        assertEquals("Madrid", can.visibleState.cityName)
        assertTrue(can.visibleState.stale)
        val lost = reduce(can, WeatherStateReducer.Event.CanbusUpdate(null))
        val units = reduce(lost, WeatherStateReducer.Event.UnitChanged(true))
        assertFalse(units.visibleState.fuenteCanbus)
        assertEquals("68°F", units.visibleState.textoCorto)
        assertTrue(units.visibleState.fromCache)
    }

    @Test fun cachePreparedBeforeAUnitChangeUsesTheCurrentUnit() {
        val fahrenheit = reduce(WeatherStateReducer.State(), WeatherStateReducer.Event.UnitChanged(true))
        val cache = apiState(20, "Madrid").copy(stale = true, fromCache = true)
        for (event in listOf(
            WeatherStateReducer.Event.InitialCacheRestored(cache),
            WeatherStateReducer.Event.OfflineCacheRestored(cache)
        )) {
            val restored = reduce(fahrenheit, event)
            assertEquals("68°F", restored.visibleState.textoCorto)
            assertEquals(20, restored.visibleState.tempCelsius)
            assertTrue(restored.visibleState.stale)
        }
    }

    @Test fun lateInitialCacheReplacesLostCanWithoutReplacingActiveCan() {
        val can = reduce(WeatherStateReducer.State(), WeatherStateReducer.Event.CanbusUpdate(25))
        val lost = reduce(can, WeatherStateReducer.Event.CanbusUpdate(null))
        val cache = apiState(18, "Madrid").copy(fromCache = true)
        val event = WeatherStateReducer.Event.InitialCacheRestored(cache)
        val fallback = reduce(lost, event)
        assertEquals(cache, fallback.visibleState)
        val active = reduce(can, event)
        assertEquals(25, active.visibleState.tempCelsius)
        assertTrue(active.visibleState.fuenteCanbus)
        assertEquals("Madrid", active.visibleState.cityName)
    }

    @Test
    fun staleApiRemainsStaleAcrossUnitsCanAndCityUntilNewApiArrives() {
        val api = reduce(WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(apiState(20, "Madrid")))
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
        val fresh = reduce(fallback, WeatherStateReducer.Event.ApiUpdate(apiState(21, "León")))
        assertFalse(fresh.visibleState.stale)
        assertFalse(fresh.visibleState.fromCache)
    }

    @Test
    fun apiWithoutCanbusBecomesTheVisibleState() {
        val reduced = WeatherStateReducer.reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(
                state = apiState(tempCelsius = 20, cityName = "Madrid")
            )
        )

        assertEquals(20, reduced.visibleState.temperatura)
        assertEquals(20, reduced.visibleState.tempCelsius)
        assertEquals("Madrid", reduced.visibleState.cityName)
        assertFalse(reduced.visibleState.fuenteCanbus)
        assertEquals(20, reduced.apiState?.tempCelsius)
    }

    @Test
    fun apiUpdateUnderCanbusRefreshesMetadataWithoutReplacingTemperature() {
        val withCanbus = reduce(
            reduce(
                WeatherStateReducer.State(),
                WeatherStateReducer.Event.ApiUpdate(
                    state = apiState(tempCelsius = 18, cityName = "Madrid", weathercode = 1)
                )
            ),
            WeatherStateReducer.Event.CanbusUpdate(25)
        )

        val refreshed = WeatherStateReducer.reduce(
            withCanbus,
            WeatherStateReducer.Event.ApiUpdate(
                state = apiState(tempCelsius = 19, cityName = "Leon", weathercode = 63)
            )
        )

        assertEquals(25, refreshed.visibleState.temperatura)
        assertEquals(25, refreshed.visibleState.tempCelsius)
        assertTrue(refreshed.visibleState.fuenteCanbus)
        assertEquals("Leon", refreshed.visibleState.cityName)
        assertEquals(63, refreshed.visibleState.weathercode)
        assertEquals(19, refreshed.apiState?.tempCelsius)
    }

    @Test
    fun losingCanbusRestoresTheLatestApiState() {
        val api = reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(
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
        assertEquals(20, fahrenheit.apiState?.tempCelsius)
        assertEquals(25, fahrenheit.canbusTemperatureCelsius)
    }

    @Test
    fun initialCacheDoesNotOverwriteLiveApiOrCanbusState() {
        val liveApi = reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(
                state = apiState(tempCelsius = 21, cityName = "Toledo", weathercode = 2)
            )
        )
        val liveCanbus = reduce(liveApi, WeatherStateReducer.Event.CanbusUpdate(27))

        val restored = WeatherStateReducer.reduce(
            liveCanbus,
            WeatherStateReducer.Event.InitialCacheRestored(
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
                state = apiState(tempCelsius = 16, cityName = "Madrid")
            )
        )

        assertEquals(16, restored.visibleState.tempCelsius)
        assertEquals("Madrid", restored.visibleState.cityName)
        assertEquals(16, restored.apiState?.tempCelsius)
        assertEquals(restored.visibleState, restored.apiState)
    }

    @Test
    fun duplicateCanbusSampleProducesNoReducerChange() {
        val api = reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(
                state = apiState(tempCelsius = 18, cityName = "Madrid")
            )
        )
        val withCanbus = reduce(api, WeatherStateReducer.Event.CanbusUpdate(25))
        val duplicate = WeatherStateReducer.reduce(
            withCanbus,
            WeatherStateReducer.Event.CanbusUpdate(25)
        )

        assertSame(withCanbus, duplicate)
    }

    @Test fun duplicateMissingCanDoesNotRebuildTheState() {
        val empty = WeatherStateReducer.State()
        assertSame(empty, reduce(empty, WeatherStateReducer.Event.CanbusUpdate(null)))
        val api = reduce(empty, WeatherStateReducer.Event.ApiUpdate(apiState(20, "Madrid")))
        assertSame(api, reduce(api, WeatherStateReducer.Event.CanbusUpdate(null)))
    }

    @Test fun missingTempCelsiusInApiOrInitialCacheEventsIsIgnoredWithoutCrashing() {
        val initial = reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(apiState(20, "Madrid"))
        )
        assertSame(initial, reduce(initial, WeatherStateReducer.Event.ApiUpdate(WeatherState())))
        val empty = WeatherStateReducer.State()
        assertSame(empty, reduce(empty, WeatherStateReducer.Event.InitialCacheRestored(WeatherState())))
    }

    @Test fun profileChangedReplacesApiBaselineWhileKeepingActiveCanbus() {
        val api = reduce(
            WeatherStateReducer.State(),
            WeatherStateReducer.Event.ApiUpdate(apiState(20, "Madrid"))
        )
        val withCan = reduce(api, WeatherStateReducer.Event.CanbusUpdate(25))
        val switched = reduce(
            withCan,
            WeatherStateReducer.Event.ProfileChanged(fahrenheit = true, cachedState = null)
        )
        assertNull(switched.apiState)
        assertEquals(25, switched.canbusTemperatureCelsius)
        assertEquals("--", switched.visibleState.cityName)
        assertEquals("77°F", switched.visibleState.textoCorto)
        assertTrue(switched.visibleState.fuenteCanbus)
    }

    @Test
    fun markStaleOnEmptyStateRemainsCleanEmpty() {
        val empty = WeatherStateReducer.State()
        assertEquals(empty, WeatherStateReducer.reduce(empty, WeatherStateReducer.Event.MarkStale))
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

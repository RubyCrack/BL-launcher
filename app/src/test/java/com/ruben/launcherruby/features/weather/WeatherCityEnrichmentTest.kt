package com.ruben.launcherruby.features.weather

import org.junit.Assert.*
import org.junit.Test

class WeatherCityEnrichmentTest {
    @Test fun apiPublicationUsesTheUnitSelectedWhileTheReadingWasBeingPrepared() {
        val units = WeatherStateReducer.reduce(WeatherStateReducer.State(), WeatherStateReducer.Event.UnitChanged(true))
        val published = api(units, 20)
        assertEquals("68°F", published.visibleState.textoCorto)
        assertEquals(20, published.visibleState.tempCelsius)
    }
    @Test fun cityOnlyUpdatesMetadataAfterCanAndUnitChange() {
        val api = api(WeatherStateReducer.State(), 20)
        val can = WeatherStateReducer.reduce(api, WeatherStateReducer.Event.CanbusUpdate(25))
        val units = WeatherStateReducer.reduce(can, WeatherStateReducer.Event.UnitChanged(true))
        val enriched = WeatherStateReducer.reduce(units,
            WeatherStateReducer.Event.CityResolved(api.apiGeneration, "Madrid"))
        assertEquals(units.visibleState.copy(cityName = "Madrid"), enriched.visibleState)
        assertEquals(units.apiState?.copy(cityName = "Madrid"), enriched.apiState)
        assertEquals("77°F", enriched.visibleState.textoCorto)
        assertEquals(20, enriched.apiTemperatureCelsius)
        val fallback = WeatherStateReducer.reduce(enriched, WeatherStateReducer.Event.CanbusUpdate(null))
        assertEquals("68°F", fallback.visibleState.textoCorto)
        assertEquals("Madrid", fallback.visibleState.cityName)
    }

    @Test fun lateCityCannotReplaceNewReadingEvenWithIdenticalTimestamp() {
        val first = api(WeatherStateReducer.State(), 20)
        val second = api(first, 22)
        assertEquals(first.apiState?.updatedAtMs, second.apiState?.updatedAtMs)
        assertEquals(second, WeatherStateReducer.reduce(second,
            WeatherStateReducer.Event.CityResolved(first.apiGeneration, "Old city")))
        assertEquals("New city", WeatherStateReducer.reduce(second,
            WeatherStateReducer.Event.CityResolved(second.apiGeneration, "New city")).visibleState.cityName)
    }

    @Test fun missingBaselineAndDuplicateCityAreNoOps() {
        val empty = WeatherStateReducer.State()
        assertEquals(empty, WeatherStateReducer.reduce(empty, WeatherStateReducer.Event.CityResolved(0, "Madrid")))
        val initial = api(empty, 20)
        val city = WeatherStateReducer.Event.CityResolved(initial.apiGeneration, "Madrid")
        val enriched = WeatherStateReducer.reduce(initial, city)
        assertEquals(enriched, WeatherStateReducer.reduce(enriched, city))
    }

    private fun api(previous: WeatherStateReducer.State, temp: Int) = WeatherStateReducer.reduce(previous,
        WeatherStateReducer.Event.ApiUpdate(temp, WeatherStateFactory.fromApi(
            temp, "☀️", 0, "--", false, 1234L)))
}

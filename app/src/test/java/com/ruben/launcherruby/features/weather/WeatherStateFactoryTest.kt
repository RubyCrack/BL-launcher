package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherStateFactoryTest {
    @Test
    fun canbusTemperaturePreservesApiMetadataAndCity() {
        val base = WeatherManager.WeatherState(
            emoji = "sun",
            weathercode = 2,
            updatedAtMs = 123L,
            stale = true,
            fromCache = true,
            cityName = "Madrid",
            tempCelsius = 18
        )

        val state = WeatherStateFactory.fromCanbus(25, base, fahrenheit = false)

        assertEquals(25, state.temperatura)
        assertEquals("25°C", state.textoCorto)
        assertEquals("Madrid", state.cityName)
        assertEquals("sun", state.emoji)
        assertEquals(2, state.weathercode)
        assertEquals(123L, state.updatedAtMs)
        assertTrue(state.stale)
        assertTrue(state.fromCache)
        assertTrue(state.fuenteCanbus)
    }

    @Test
    fun changingDisplayUnitPreservesFreshnessAndSourceMetadata() {
        val cached = WeatherManager.WeatherState(
            temperatura = 20,
            textoCorto = "20°C",
            unidad = "°C",
            updatedAtMs = 456L,
            stale = true,
            fromCache = true,
            cityName = "Madrid",
            tempCelsius = 20
        )

        val fahrenheit = WeatherStateFactory.redisplay(cached, 20, fahrenheit = true)

        assertEquals(68, fahrenheit.temperatura)
        assertEquals("68°F", fahrenheit.textoCorto)
        assertEquals("°F", fahrenheit.unidad)
        assertEquals(456L, fahrenheit.updatedAtMs)
        assertTrue(fahrenheit.stale)
        assertTrue(fahrenheit.fromCache)
        assertEquals("Madrid", fahrenheit.cityName)
    }

    @Test
    fun freshApiStateUsesInjectedTimestampAndClearsCacheFlags() {
        val state = WeatherStateFactory.fromApi(
            tempCelsius = 12,
            emoji = "rain",
            weathercode = 63,
            cityName = "Leon",
            fahrenheit = false,
            nowMs = 789L
        )

        assertEquals(789L, state.updatedAtMs)
        assertEquals("Leon", state.cityName)
        assertFalse(state.stale)
        assertFalse(state.fromCache)
        assertFalse(state.fuenteCanbus)
    }

    @Test fun mergeApiIntoCanbusKeepsCanbusTemperatureAndCopiesFreshApiMetadata() {
        val cached = WeatherManager.WeatherState(emoji = "sun", weathercode = 2, updatedAtMs = 50L, stale = true, fromCache = true, cityName = "Madrid")
        val canbus = WeatherStateFactory.fromCanbus(25, cached, fahrenheit = true)
        val api = WeatherManager.WeatherState(emoji = "rain", weathercode = 63, cityName = "Leon", updatedAtMs = 99L, stale = false, fromCache = false)
        val merged = WeatherStateFactory.mergeApiIntoCanbus(canbus, api)
        assertEquals(77, merged.temperatura)
        assertEquals("77°F", merged.textoCorto)
        assertEquals(25, merged.tempCelsius)
        assertEquals("°F", merged.unidad)
        assertTrue(merged.fuenteCanbus)
        assertEquals("rain", merged.emoji)
        assertEquals(63, merged.weathercode)
        assertEquals("Leon", merged.cityName)
        assertEquals(99L, merged.updatedAtMs)
        assertFalse(merged.stale)
        assertFalse(merged.fromCache)
    }
}

package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherCacheDecoderTest {
    @Test fun zeroDegreeCacheWithoutAConditionRemainsValidAndDoesNotInventSunshine() {
        val record = WeatherCacheDecoder.decode(FakeCacheValues(WeatherCacheKeys.TEMP_CELSIUS to 0))!!
        val state = WeatherStateFactory.fromCache(record, fahrenheit = false, stale = true)
        val ui = com.ruben.launcherruby.ui.home.HomeWeatherUiMapper.map(state)
        assertEquals("0°", ui.tempStr)
        assertEquals("CACHE", ui.sourceLabel)
        assertEquals("Tiempo · cache", ui.weatherDesc)
    }

    @Test
    fun returnsNullWithoutAnyStoredTemperature() {
        assertNull(WeatherCacheDecoder.decode(FakeCacheValues()))
    }

    @Test
    fun canonicalCelsiusWinsOverLegacyDisplayValue() {
        val record = WeatherCacheDecoder.decode(
            FakeCacheValues(
                WeatherCacheKeys.TEMP_CELSIUS to 20,
                WeatherCacheKeys.TEMP_DISPLAY to 99,
                WeatherCacheKeys.UNIT to "°F",
                WeatherCacheKeys.EMOJI to "sun",
                WeatherCacheKeys.CODE to 2,
                WeatherCacheKeys.CITY to "Madrid",
                WeatherCacheKeys.LAST_FETCH to 123L,
                WeatherCacheKeys.LAST_ATTEMPT to 120L
            )
        )!!

        assertEquals(20, record.tempCelsius)
        assertTrue(record.hasCanonicalCelsius)
        assertEquals("20°C", record.diagnosticTempText)
        assertEquals("sun", record.emoji)
        assertEquals(2, record.weathercode)
        assertEquals("Madrid", record.cityName)
        assertEquals(123L, record.lastFetchMs)
        assertEquals(120L, record.lastAttemptMs)
    }

    @Test
    fun legacyFahrenheitCacheMigratesToCelsius() {
        val record = WeatherCacheDecoder.decode(
            FakeCacheValues(
                WeatherCacheKeys.TEMP_DISPLAY to 68,
                WeatherCacheKeys.UNIT to "°F"
            )
        )!!

        assertEquals(20, record.tempCelsius)
        assertFalse(record.hasCanonicalCelsius)
        assertEquals("68°F", record.diagnosticTempText)
    }

    private class FakeCacheValues(vararg values: Pair<String, Any?>) : WeatherCacheValues {
        private val values = mapOf(*values)

        override fun contains(key: String): Boolean = values.containsKey(key)
        override fun getInt(key: String, fallback: Int): Int = values[key] as? Int ?: fallback
        override fun getLong(key: String, fallback: Long): Long = values[key] as? Long ?: fallback
        override fun getString(key: String, fallback: String): String = values[key] as? String ?: fallback
    }
}

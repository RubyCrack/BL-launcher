package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherCacheDecoderTest {
    @Test fun rejectsUnknownLegacyUnitsButKeepsCanonicalCelsius() {
        assertNull(WeatherCacheDecoder.decode(FakeCacheValues(
            WeatherCacheKeys.TEMP_DISPLAY to 293, WeatherCacheKeys.UNIT to "°K")))
        assertEquals(20, WeatherCacheDecoder.decode(FakeCacheValues(
            WeatherCacheKeys.TEMP_CELSIUS to 20, WeatherCacheKeys.UNIT to "°K"))!!.tempCelsius)
    }
    @Test fun rejectsExtremeCanonicalAndLegacyValuesBeforeConversionCanOverflow() {
        for (value in listOf(Int.MIN_VALUE, Int.MAX_VALUE, 101, -101)) {
            assertNull(WeatherCacheDecoder.decode(FakeCacheValues(WeatherCacheKeys.TEMP_CELSIUS to value)))
        }
        for (value in listOf(Int.MIN_VALUE, Int.MAX_VALUE, 213, -149)) {
            assertNull(WeatherCacheDecoder.decode(FakeCacheValues(
                WeatherCacheKeys.TEMP_DISPLAY to value, WeatherCacheKeys.UNIT to "°F")))
        }
    }

    @Test fun cachedCoordinatesRemainOptionalForLegacyRecordsAndRejectInvalidValues() {
        val temperature = WeatherCacheKeys.TEMP_CELSIUS to 20
        assertNull(WeatherCacheDecoder.decode(FakeCacheValues(temperature))!!.coordinates)
        for ((latitude, longitude) in listOf("NaN" to "0", "91" to "0", "0" to "Infinity", "0" to "-181", "bad" to "0")) {
            assertNull(WeatherCacheDecoder.decode(FakeCacheValues(temperature,
                WeatherCacheKeys.LATITUDE to latitude, WeatherCacheKeys.LONGITUDE to longitude))!!.coordinates)
        }
        assertEquals(WeatherLocationPolicy.Coordinates(40.4168, -3.7038),
            WeatherCacheDecoder.decode(FakeCacheValues(temperature,
                WeatherCacheKeys.LATITUDE to "40.4168", WeatherCacheKeys.LONGITUDE to "-3.7038"))!!.coordinates)
    }
    @Test fun zeroDegreeCacheWithoutAConditionRemainsValidAndDoesNotInventSunshine() {
        val record = WeatherCacheDecoder.decode(FakeCacheValues(WeatherCacheKeys.TEMP_CELSIUS to 0))!!
        val state = WeatherStateFactory.fromCache(record, fahrenheit = false, stale = true)
        val ui = com.ruben.launcherruby.ui.home.HomeWeatherUiMapper.map(state)
        assertEquals("0°", ui.tempStr)
        assertEquals("Último dato", ui.sourceLabel)
        assertEquals("Sin datos del tiempo · guardado", ui.weatherDesc)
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
        override fun getInt(key: String, fallback: Int): Int = values[key]?.let { it as Int } ?: fallback
        override fun getLong(key: String, fallback: Long): Long = values[key]?.let { it as Long } ?: fallback
        override fun getString(key: String, fallback: String): String = values[key]?.let { it as String } ?: fallback
    }
}

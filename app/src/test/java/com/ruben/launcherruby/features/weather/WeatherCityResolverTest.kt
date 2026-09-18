package com.ruben.launcherruby.features.weather

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class WeatherCityResolverTest {
    @Test
    fun sameCellUsesCachedCityWithoutCallingGeocoderAgain() = runBlocking {
        var calls = 0
        val resolver = WeatherCityResolver { _, _ ->
            calls++
            "Madrid"
        }

        assertEquals("Madrid", resolver.resolve(40.4168, -3.7038))
        assertEquals("Madrid", resolver.resolve(40.4170, -3.7040))
        assertEquals(1, calls)
    }

    @Test
    fun geocoderFailureOnDifferentCellReturnsUnknownAndKeepsCacheForReturn() = runBlocking {
        var answer: String? = "Madrid"
        val resolver = WeatherCityResolver { _, _ -> answer }
        assertEquals("Madrid", resolver.resolve(40.4168, -3.7038))

        answer = null
        assertEquals("--", resolver.resolve(41.3874, 2.1686))
        assertEquals("Madrid", resolver.resolve(40.4168, -3.7038))
    }

    @Test
    fun firstGeocoderFailureUsesUnknownCity() = runBlocking {
        val resolver = WeatherCityResolver { _, _ -> null }

        assertEquals("--", resolver.resolve(40.4168, -3.7038))
    }
}

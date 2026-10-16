package com.ruben.launcherruby.features.weather

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherCityResolverTest {
    @org.junit.Test fun restoredCityAvoidsAnotherGeocodeOnlyWithinItsCoordinateCell() = kotlinx.coroutines.runBlocking {
        var calls = 0
        val resolver = WeatherCityResolver { _, _ -> calls++; "New city" }
        resolver.restore(40.0, -3.0, "Madrid")
        org.junit.Assert.assertEquals("Madrid", resolver.resolve(40.001, -3.001))
        org.junit.Assert.assertEquals(0, calls)
        org.junit.Assert.assertEquals("New city", resolver.resolve(41.0, 2.0))
        org.junit.Assert.assertEquals(1, calls)
        resolver.restore(42.0, 3.0, "--")
        org.junit.Assert.assertNull(resolver.cachedCity(42.0, 3.0))
    }

    @Test
    fun cacheLookupNeverCallsGeocoderAndOnlyReturnsMatchingCell() = runBlocking {
        var calls = 0
        val resolver = WeatherCityResolver { _, _ -> calls++; "Madrid" }
        assertNull(resolver.cachedCity(40.4168, -3.7038))
        assertEquals(0, calls)
        resolver.resolve(40.4168, -3.7038)
        assertEquals("Madrid", resolver.cachedCity(40.4170, -3.7040))
        assertNull(resolver.cachedCity(40.4140, -3.7038)) // Adjacent latitude cell.
        assertNull(resolver.cachedCity(40.4168, -3.7140)) // Adjacent longitude cell.
        assertNull(resolver.cachedCity(41.3874, 2.1686))
        assertEquals(1, calls)
    }

    @Test
    fun failedResolutionDoesNotAssociateOldCityWithNewCell() = runBlocking {
        var answer: String? = "Madrid"
        val resolver = WeatherCityResolver { _, _ -> answer }
        resolver.resolve(40.4168, -3.7038)
        answer = null
        resolver.resolve(41.3874, 2.1686)
        assertNull(resolver.cachedCity(41.3874, 2.1686))
        assertEquals("Madrid", resolver.cachedCity(40.4168, -3.7038))
    }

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

package com.ruben.launcherruby.features.weather

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherCityResolverTest {
    @Test fun restoredCityAvoidsAnotherGeocodeOnlyWithinItsCoordinateCell() = runTest {
        var calls = 0
        val resolver = WeatherCityResolver { _, _ -> calls++; "New city" }
        resolver.restore(40.0, -3.0, "Madrid")
        assertEquals("Madrid", resolver.resolve(40.001, -3.001))
        assertEquals(0, calls)
        assertEquals("New city", resolver.resolve(41.0, 2.0))
        assertEquals(1, calls)
        resolver.restore(42.0, 3.0, "--")
        assertNull(resolver.cachedCity(42.0, 3.0))
    }

    @Test
    fun cacheLookupNeverCallsGeocoderAndOnlyReturnsMatchingCell() = runTest {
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
    fun failedResolutionDoesNotAssociateOldCityWithNewCell() = runTest {
        var answer: String? = "Madrid"
        val resolver = WeatherCityResolver { _, _ -> answer }
        resolver.resolve(40.4168, -3.7038)
        answer = null
        resolver.resolve(41.3874, 2.1686)
        assertNull(resolver.cachedCity(41.3874, 2.1686))
        assertEquals("Madrid", resolver.cachedCity(40.4168, -3.7038))
    }

    @Test
    fun sameCellUsesCachedCityWithoutCallingGeocoderAgain() = runTest {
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
    fun geocoderFailureOnDifferentCellReturnsUnknownAndKeepsCacheForReturn() = runTest {
        var answer: String? = "Madrid"
        val resolver = WeatherCityResolver { _, _ -> answer }
        assertEquals("Madrid", resolver.resolve(40.4168, -3.7038))

        answer = null
        assertEquals("--", resolver.resolve(41.3874, 2.1686))
        assertEquals("Madrid", resolver.resolve(40.4168, -3.7038))
    }

    @Test
    fun firstGeocoderFailureUsesUnknownCity() = runTest {
        val resolver = WeatherCityResolver { _, _ -> null }

        assertEquals("--", resolver.resolve(40.4168, -3.7038))
    }

    @Test
    fun nonFiniteCoordinatesDoNotResolveOrAliasOriginCell() = runTest {
        var calls = 0
        val resolver = WeatherCityResolver { _, _ -> calls++; "Origin" }
        resolver.restore(Double.NaN, 0.0, "Fake")
        assertNull(resolver.cachedCity(0.0, 0.0))
        assertNull(resolver.cachedCity(Double.NaN, 0.0))
        assertEquals("--", resolver.resolve(Double.NaN, 0.0))
        assertEquals(0, calls)
    }
}

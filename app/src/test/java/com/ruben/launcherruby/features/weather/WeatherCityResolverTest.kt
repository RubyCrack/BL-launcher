package com.ruben.launcherruby.features.weather

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherCityResolverTest {
    @Test fun restoredCityAvoidsAnotherGeocodeOnlyWithinItsCoordinateCell() = runTest {
        var calls = 0
        val resolver = WeatherCityResolver { _, _ -> calls++; WeatherCityResolver.City("New city") }
        resolver.restore(40.0, -3.0, "Madrid")
        assertEquals("Madrid", resolver.resolve(40.001, -3.001)?.name)
        assertEquals(0, calls)
        assertEquals("New city", resolver.resolve(41.0, 2.0)?.name)
        assertEquals(1, calls)
        resolver.restore(42.0, 3.0, "--")
        assertNull(resolver.cachedCity(42.0, 3.0))
    }

    @Test
    fun cacheLookupNeverCallsGeocoderAndOnlyReturnsMatchingCell() = runTest {
        var calls = 0
        val resolver = WeatherCityResolver { _, _ -> calls++; WeatherCityResolver.City("Madrid", 3L) }
        assertNull(resolver.cachedCity(40.4168, -3.7038))
        assertEquals(0, calls)
        val city = requireNotNull(resolver.resolve(40.4168, -3.7038))
        assertEquals(3L, city.gpsRevision)
        assertNull(resolver.cachedCity(40.4168, -3.7038))
        resolver.restore(40.4168, -3.7038, city.name)
        assertEquals("Madrid", resolver.cachedCity(40.4170, -3.7040))
        assertNull(resolver.cachedCity(40.4140, -3.7038)) // Adjacent latitude cell.
        assertNull(resolver.cachedCity(40.4168, -3.7140)) // Adjacent longitude cell.
        assertNull(resolver.cachedCity(41.3874, 2.1686))
        assertEquals(1, calls)
    }

    @Test
    fun failedResolutionDoesNotAssociateOldCityWithNewCell() = runTest {
        val resolver = WeatherCityResolver { _, _ -> null }
        resolver.restore(40.4168, -3.7038, "Madrid")
        assertNull(resolver.resolve(41.3874, 2.1686))
        assertNull(resolver.cachedCity(41.3874, 2.1686))
        assertEquals("Madrid", resolver.cachedCity(40.4168, -3.7038))
    }

    @Test
    fun sameCellUsesCachedCityWithoutCallingGeocoderAgain() = runTest {
        var calls = 0
        val resolver = WeatherCityResolver { _, _ ->
            calls++
            WeatherCityResolver.City("Madrid")
        }

        val city = requireNotNull(resolver.resolve(40.4168, -3.7038))
        assertEquals("Madrid", city.name)
        resolver.restore(40.4168, -3.7038, city.name)
        assertEquals("Madrid", resolver.resolve(40.4170, -3.7040)?.name)
        assertEquals(1, calls)
    }

    @Test
    fun geocoderFailureOnDifferentCellReturnsUnknownAndKeepsCacheForReturn() = runTest {
        val resolver = WeatherCityResolver { _, _ -> null }
        resolver.restore(40.4168, -3.7038, "Madrid")

        assertNull(resolver.resolve(41.3874, 2.1686))
        assertEquals("Madrid", resolver.resolve(40.4168, -3.7038)?.name)
    }

    @Test
    fun firstGeocoderFailureUsesUnknownCity() = runTest {
        val resolver = WeatherCityResolver { _, _ -> null }

        assertNull(resolver.resolve(40.4168, -3.7038))
    }

    @Test
    fun nonFiniteCoordinatesDoNotResolveOrAliasOriginCell() = runTest {
        var calls = 0
        val resolver = WeatherCityResolver { _, _ -> calls++; WeatherCityResolver.City("Origin") }
        resolver.restore(Double.NaN, 0.0, "Fake")
        assertNull(resolver.cachedCity(0.0, 0.0))
        assertNull(resolver.cachedCity(Double.NaN, 0.0))
        assertNull(resolver.resolve(Double.NaN, 0.0))
        assertEquals(0, calls)
    }
}

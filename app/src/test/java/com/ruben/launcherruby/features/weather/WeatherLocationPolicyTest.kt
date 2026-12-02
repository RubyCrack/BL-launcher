package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherLocationPolicyTest {
    @Test fun webGeocodingAcceptsOnlyRecentMonotonicGpsFixes() {
        val coordinates = WeatherLocationPolicy.Coordinates(40.0, -3.0)
        fun eligible(sample: Long) = WeatherLocationPolicy.GpsFix(coordinates, sample).recentCoordinates(100_000L)
        assertEquals(coordinates, eligible(40_000L))
        assertEquals(null, eligible(39_999L))
        assertEquals(null, eligible(0L))
        assertEquals(null, eligible(100_001L))
        assertEquals(null, WeatherLocationPolicy.GpsFix(WeatherLocationPolicy.Coordinates(Double.NaN, 0.0),
            100_000L).recentCoordinates(100_000L))
    }


    @Test fun coordinatesRejectNonFiniteAndOutOfRangeValues() {
        for (latitude in listOf(Double.NaN, Double.POSITIVE_INFINITY, -90.1, 90.1)) {
            assertFalse(WeatherLocationPolicy.Coordinates(latitude, 0.0).isValid())
        }
        for (longitude in listOf(Double.NaN, Double.NEGATIVE_INFINITY, -180.1, 180.1)) {
            assertFalse(WeatherLocationPolicy.Coordinates(0.0, longitude).isValid())
        }
        assertTrue(WeatherLocationPolicy.Coordinates(-90.0, 180.0).isValid())
        assertTrue(WeatherLocationPolicy.Coordinates(0.0, 0.0).isValid())
    }

    @Test
    fun hasMovedBeyond_usaCoordenadasInmutablesParaDetectarUnDesplazamientoSignificativo() {
        val madrid = WeatherLocationPolicy.Coordinates(40.4168, -3.7038)
        val barcelona = WeatherLocationPolicy.Coordinates(41.3874, 2.1686)

        assertTrue(WeatherLocationPolicy.hasMovedBeyond(madrid, barcelona, 10_000f))
    }

    @Test
    fun hasMovedBeyond_noSolicitaActualizacionParaLaMismaUbicacion() {
        val madrid = WeatherLocationPolicy.Coordinates(40.4168, -3.7038)

        assertFalse(WeatherLocationPolicy.hasMovedBeyond(madrid, madrid, 10_000f))
    }

    @Test
    fun hasMovedBeyond_handlesAntipodalPointsWithoutNaN() {
        val a = WeatherLocationPolicy.Coordinates(0.0, 0.0)
        val b = WeatherLocationPolicy.Coordinates(0.0, 180.0)
        assertTrue(WeatherLocationPolicy.hasMovedBeyond(a, b, 10_000f))
    }
}

package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherLocationPolicyTest {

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
}

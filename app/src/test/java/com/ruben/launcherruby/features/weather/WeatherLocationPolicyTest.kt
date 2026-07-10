package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherLocationPolicyTest {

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

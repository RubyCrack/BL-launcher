package com.ruben.launcherruby.ui.home.telemetry

import org.junit.Assert.assertEquals
import org.junit.Test

class TripComputerTest {

    @Test
    fun `constante velocidad de 60kmh durante 1 hora acumula 60km`() {
        val trip = TripComputer()
        var now = 0L
        trip.update(60, now)
        repeat(60) {
            now += 60_000L
            trip.update(60, now)
        }
        assertEquals(60.0, trip.distanceKm, 0.5)
        assertEquals(60.0, trip.avgSpeedKmh, 0.5)
    }

    @Test
    fun `velocidad desconocida (negativa) no acumula distancia`() {
        val trip = TripComputer()
        trip.update(60, 0L)
        trip.update(-1, 60_000L)
        trip.update(-1, 120_000L)
        assertEquals(0.0, trip.distanceKm, 0.001)
    }

    @Test
    fun `reset limpia distancia, tiempo y velocidad media`() {
        val trip = TripComputer()
        trip.update(60, 0L)
        trip.update(60, 3_600_000L)
        trip.reset()
        assertEquals(0.0, trip.distanceKm, 0.001)
        assertEquals(0L, trip.elapsedMillis)
        assertEquals(0.0, trip.avgSpeedKmh, 0.001)
    }
}

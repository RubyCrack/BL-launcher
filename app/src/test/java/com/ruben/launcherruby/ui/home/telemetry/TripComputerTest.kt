package com.ruben.launcherruby.ui.home.telemetry

import org.junit.Assert.assertEquals
import org.junit.Test

class TripComputerTest {

    @Test
    fun `constante velocidad de 60kmh durante 1 hora acumula 60km`() {
        val trip = TripComputer()
        var now = 0L
        trip.update(60, now)
        // 3600 ticks de 1 segundo (1000ms) = 1 hora
        repeat(3600) {
            now += 1_000L
            trip.update(60, now)
        }
        assertEquals(60.0, trip.distanceKm, 0.5)
        assertEquals(60.0, trip.avgSpeedKmh, 0.5)
        assertEquals(3_600_000L, trip.elapsedMillis)
    }

    @Test
    fun `velocidad desconocida (negativa) pausa la integracion de distancia y tiempo`() {
        val trip = TripComputer()
        var now = 0L
        trip.update(60, now)
        now += 1_000L
        trip.update(-1, now) // Caída de señal (ej. timeout OBD)
        now += 1_000L
        trip.update(-1, now) // Sigue sin señal
        
        // El tiempo de viaje no debió avanzar durante la desconexión
        assertEquals(0.0, trip.distanceKm, 0.001)
        assertEquals(0L, trip.elapsedMillis)
    }

    @Test
    fun `deep sleep ignora el hueco de tiempo`() {
        val trip = TripComputer()
        var now = 0L
        trip.update(60, now)
        now += 1_000L
        trip.update(60, now)
        
        // 12 horas de deep sleep sin updates
        now += 12 * 3_600_000L
        trip.update(60, now) // Coche despierta y manda nuevo update
        
        // Solo sumó el primer segundo
        assertEquals(1000L, trip.elapsedMillis)
    }

    @Test
    fun `reset limpia distancia, tiempo y velocidad media`() {
        val trip = TripComputer()
        trip.update(60, 0L)
        trip.update(60, 1_000L)
        trip.reset()
        assertEquals(0.0, trip.distanceKm, 0.001)
        assertEquals(0L, trip.elapsedMillis)
        assertEquals(0.0, trip.avgSpeedKmh, 0.001)
    }

    @Test
    fun `ticks de una velocidad constante suman todo el trayecto`() {
        val trip = TripComputer()
        trip.tick(90, 1_000L, 1_000L)
        repeat(20) { second ->
            val now = 2_000L + second * 1_000L
            trip.tick(90, now, now)
        }

        assertEquals(20_000L, trip.elapsedMillis)
        assertEquals(0.5, trip.distanceKm, 0.001)
    }

    @Test
    fun `muestra obsoleta pausa el viaje hasta una muestra nueva`() {
        val trip = TripComputer()
        trip.tick(72, 1_000L, 1_000L)
        trip.tick(72, 2_000L, 2_000L)
        trip.tick(72, 2_000L, 8_000L)
        trip.tick(72, 9_000L, 9_000L)
        trip.tick(72, 10_000L, 10_000L)

        assertEquals(2_000L, trip.elapsedMillis)
        assertEquals(0.04, trip.distanceKm, 0.001)
    }

    @Test
    fun `pausa de Home no integra el tiempo fuera de pantalla`() {
        val trip = TripComputer()
        trip.tick(60, 1_000L, 1_000L)
        trip.tick(60, 2_000L, 2_000L)
        trip.pause()
        trip.tick(60, 3_000L, 3_000L)
        trip.tick(60, 4_000L, 4_000L)

        assertEquals(2_000L, trip.elapsedMillis)
        assertEquals(2.0 / 60.0, trip.distanceKm, 0.001)
    }
}

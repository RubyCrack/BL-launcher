package com.ruben.launcherruby.ui.home.telemetry

import org.junit.Assert.assertEquals
import org.junit.Test

class TripComputerTest {

    @Test fun accOffWhileHomeRemainsResumedDoesNotCountFreshPreSleepSpeed() {
        val trip = TripComputer()
        trip.tick(60, 1000L, 1000L)
        trip.tick(60, 2000L, 2000L)
        trip.tick(60, 2000L, 3000L, powerAwake = false, powerRevision = 1L)
        trip.tick(60, 2000L, 4000L, powerAwake = false, powerRevision = 1L)
        trip.tick(60, 5000L, 5000L, powerRevision = 1L)
        trip.tick(60, 6000L, 6000L, powerRevision = 1L)
        assertEquals(2000L, trip.elapsedMillis)
        assertEquals(2.0 / 60.0, trip.distanceKm, 0.000001)
    }

    @Test fun anOffOnConflatedBetweenTicksStillCutsThePreviousInterval() {
        val trip = TripComputer()
        trip.tick(60, 1000L, 1000L)
        trip.tick(60, 2000L, 2000L)
        trip.tick(60, 3000L, 3000L, powerRevision = 1L)
        trip.tick(60, 4000L, 4000L, powerRevision = 1L)
        assertEquals(2000L, trip.elapsedMillis)
    }

    @Test fun gapsAtFiveSecondsCountButLongerGapsOnlyReanchor() {
        val trip = TripComputer()
        trip.tick(72, 1000L, 1000L)
        trip.tick(72, 6000L, 6000L)
        trip.tick(72, 11001L, 11001L)
        trip.tick(72, 12001L, 12001L)
        assertEquals(6000L, trip.elapsedMillis)
        assertEquals(0.12, trip.distanceKm, 0.000001)
    }

    @Test fun oldSpeedCannotBeReusedAfterAConflatedPowerCycle() {
        val trip = TripComputer()
        trip.tick(60, 1000L, 1000L)
        trip.tick(60, 2000L, 2000L)
        trip.tick(60, 2000L, 3000L, powerRevision = 1L)
        trip.tick(60, 2000L, 4000L, powerRevision = 1L)
        trip.tick(60, 5000L, 5000L, powerRevision = 1L)
        trip.tick(60, 6000L, 6000L, powerRevision = 1L)
        assertEquals(2000L, trip.elapsedMillis)
    }

    @Test fun wakingRequiresASampleAtOrAfterTheObservedWake() {
        val trip = TripComputer()
        trip.tick(60, 1000L, 1000L)
        trip.tick(60, 2000L, 2000L)
        trip.tick(60, 2000L, 3000L, powerAwake = false, powerRevision = 1L)
        trip.tick(60, 4500L, 5000L, powerRevision = 1L)
        trip.tick(60, 4500L, 6000L, powerRevision = 1L)
        trip.tick(60, 7000L, 7000L, powerRevision = 1L)
        trip.tick(60, 8000L, 8000L, powerRevision = 1L)
        assertEquals(2000L, trip.elapsedMillis)
    }

    @Test fun stationaryTrafficLightsCountTimeWithoutAddingDistanceOrInventingSpeed() {
        val trip = TripComputer()
        trip.tick(0, 1000L, 1000L)
        repeat(30) { index ->
            val now = 2000L + index * 1000L
            trip.tick(0, now, now)
        }
        assertEquals(30000L, trip.elapsedMillis)
        assertEquals(0.0, trip.distanceKm, 0.0)
        assertEquals(0.0, trip.avgSpeedKmh, 0.0)
    }

    @Test fun missingFutureAndExpiredSamplesBreakTheIntervalBeforeRecovery() {
        for (sampleAt in listOf(null, 0L, -1L, 9000L, 1000L)) {
            val trip = TripComputer()
            trip.tick(60, 1000L, 1000L)
            trip.tick(60, 2000L, 2000L)
            trip.tick(60, sampleAt, 8000L)
            trip.tick(60, 9000L, 9000L)
            trip.tick(60, 10000L, 10000L)
            assertEquals("sampleAt=$sampleAt", 2000L, trip.elapsedMillis)
        }
    }

    @Test
    fun `constante velocidad de 60kmh durante 1 hora acumula 60km`() {
        val trip = TripComputer()
        var now = 1_000L
        trip.tick(60, now, now)
        // 3600 ticks de 1 segundo (1000ms) = 1 hora
        repeat(3600) {
            now += 1_000L
            trip.tick(60, now, now)
        }
        assertEquals(60.0, trip.distanceKm, 0.5)
        assertEquals(60.0, trip.avgSpeedKmh, 0.5)
        assertEquals(3_600_000L, trip.elapsedMillis)
    }

    @Test
    fun `velocidad desconocida (negativa) pausa la integracion de distancia y tiempo`() {
        val trip = TripComputer()
        var now = 1_000L
        trip.tick(60, now, now)
        now += 1_000L
        trip.tick(-1, now, now) // Caída de señal (ej. timeout OBD)
        now += 1_000L
        trip.tick(-1, now, now) // Sigue sin señal
        
        // El tiempo de viaje no debió avanzar durante la desconexión
        assertEquals(0.0, trip.distanceKm, 0.001)
        assertEquals(0L, trip.elapsedMillis)
    }

    @Test
    fun `deep sleep ignora el hueco de tiempo`() {
        val trip = TripComputer()
        var now = 1_000L
        trip.tick(60, now, now)
        now += 1_000L
        trip.tick(60, now, now)
        
        // 12 horas de deep sleep sin updates
        now += 12 * 3_600_000L
        trip.tick(60, now, now) // Coche despierta y manda nuevo update
        
        // Solo sumó el primer segundo
        assertEquals(1000L, trip.elapsedMillis)
    }

    @Test
    fun `reset limpia distancia, tiempo y velocidad media`() {
        val trip = TripComputer()
        trip.tick(60, 1_000L, 1_000L)
        trip.tick(60, 2_000L, 2_000L)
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

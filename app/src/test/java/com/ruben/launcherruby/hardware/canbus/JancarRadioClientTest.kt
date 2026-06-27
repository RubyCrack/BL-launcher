package com.ruben.launcherruby.hardware.canbus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JancarRadioClientTest {

    @Test fun snapshotDiagnosticLines_conDatosReales_exponeEmisoraYFrecuencia() {
        val snapshot = JancarRadioClient.RadioSnapshot(
            freqRaw = 9810,
            band = 0,
            stationName = "Rock FM",
            stereo = true,
            lastSampleAtMs = 1_000L,
            lastEvent = "poll"
        )

        assertEquals(
            listOf(
                "freqRaw=9810",
                "freqFmGuess=98.1",
                "band=0",
                "stationName=Rock FM",
                "stereo=true",
                "gettersRespondedWithoutOpen=true",
                "lastSampleAgeMs=500",
                "lastEvent=poll"
            ),
            snapshot.toDiagnosticLines(nowMs = 1_500L)
        )
    }

    @Test fun snapshotDiagnosticLines_sinDatos_marcaGettersSinRespuesta() {
        val snapshot = JancarRadioClient.RadioSnapshot()

        assertEquals(
            listOf(
                "freqRaw=--",
                "freqFmGuess=--",
                "band=--",
                "stationName=--",
                "stereo=--",
                "gettersRespondedWithoutOpen=false",
                "lastSampleAgeMs=--",
                "lastEvent=idle"
            ),
            snapshot.toDiagnosticLines(nowMs = 1_500L)
        )
    }

    @Test fun freqFmGuess_soloFormateaEnRangoFmPlausible() {
        // 98.10 MHz cae en rango FM -> se formatea.
        assertEquals(
            "98.1",
            JancarRadioClient.RadioSnapshot(freqRaw = 9810).toDiagnosticLines(nowMs = 0L)[1]
                .substringAfter("=")
        )
        // Frecuencia AM (1000 kHz) fuera de rango FM -> no se inventa MHz.
        assertEquals(
            "--",
            JancarRadioClient.RadioSnapshot(freqRaw = 1000).toDiagnosticLines(nowMs = 0L)[1]
                .substringAfter("=")
        )
    }

    @Test fun hasKnownFrequency_requiresGetterValue() {
        assertFalse(JancarRadioClient.RadioSnapshot().hasKnownFrequency)
        assertTrue(JancarRadioClient.RadioSnapshot(freqRaw = 9810).hasKnownFrequency)
        assertTrue(JancarRadioClient.RadioSnapshot(freqRaw = 1000).hasKnownFrequency)
    }
}

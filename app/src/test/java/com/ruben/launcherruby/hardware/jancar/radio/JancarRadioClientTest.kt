package com.ruben.launcherruby.hardware.jancar.radio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JancarRadioClientTest {

    @Test fun snapshotDiagnosticLines_conDatosReales_exponeEmisoraYFrecuencia() {
        val snapshot = JancarRadioClient.RadioSnapshot(
            freqRaw = 100300,
            band = 1,
            stationName = "Rock FM",
            stereo = true,
            lastSampleAtMs = 1_000L,
            lastEvent = "poll"
        )

        assertEquals(
            listOf(
                "freqRaw=100300",
                "freqFmGuess=100.3",
                "band=1",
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
        // La unidad real entrega FM en kHz: 87500 -> 87.5 MHz.
        assertEquals(
            "87.5",
            JancarRadioClient.RadioSnapshot(freqRaw = 87500).toDiagnosticLines(nowMs = 0L)[1]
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
        assertTrue(JancarRadioClient.RadioSnapshot(freqRaw = 100300).hasKnownFrequency)
        assertTrue(JancarRadioClient.RadioSnapshot(freqRaw = 1000).hasKnownFrequency)
    }

    @Test fun fmFrequencyLabel_formatsPlausibleFmValuesWithUnit() {
        assertEquals(
            "100.3 MHz",
            JancarRadioClient.RadioSnapshot(freqRaw = 100300).fmFrequencyLabel
        )
        assertEquals(
            "",
            JancarRadioClient.RadioSnapshot(freqRaw = 8750).fmFrequencyLabel
        )
        assertEquals("", JancarRadioClient.RadioSnapshot(freqRaw = 1000).fmFrequencyLabel)
        assertEquals("", JancarRadioClient.RadioSnapshot().fmFrequencyLabel)
    }

    @Test fun fmPreservesEuropeanFiftyKhzSteps() {
        assertEquals("95.45 MHz", JancarRadioClient.RadioSnapshot(freqRaw = 95450).fmFrequencyLabel)
        assertEquals("95.4 MHz", JancarRadioClient.RadioSnapshot(freqRaw = 95400).fmFrequencyLabel)
        assertEquals("", JancarRadioClient.RadioSnapshot(freqRaw = 9540).fmFrequencyLabel)
    }
}

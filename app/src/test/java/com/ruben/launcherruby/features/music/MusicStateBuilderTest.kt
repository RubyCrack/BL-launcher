package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicStateBuilderTest {

    private val builder = MusicStateBuilder(RadioMetadataDetector())

    @Test fun nativeRadio_withRds_showsStationThenFrequency() {
        val state = builder.build(
            inputs(stationName = "Rock FM", frequency = "100.3 MHz")
        ).state

        assertEquals("Rock FM", state.titulo)
        assertEquals("100.3 MHz", state.artista)
        assertEquals("100.3 MHz", state.frecuenciaRadio)
        assertEquals(true, state.esRadio)
        assertEquals(true, state.radioUsesSkip)
    }

    @Test fun nativeRadio_withoutRds_promotesFrequencyToTitle() {
        val state = builder.build(
            inputs(stationName = "", frequency = "100.3 MHz")
        ).state

        assertEquals("100.3 MHz", state.titulo)
        assertEquals("", state.artista)
    }

    @Test fun nativeRadio_withoutOemMetadata_usesRadioFmFallback() {
        val state = builder.build(inputs(stationName = "", frequency = "")).state

        assertEquals("Radio FM", state.titulo)
        assertEquals("", state.artista)
    }

    @Test fun nativeRadioSeeking_isExposedWithoutDiscardingFrequency() {
        val state = builder.build(
            inputs(stationName = "Rock FM", frequency = "100.3 MHz", seeking = true)
        ).state

        assertEquals(true, state.radioSeeking)
        assertEquals("100.3 MHz", state.frecuenciaRadio)
    }

    private fun inputs(
        stationName: String,
        frequency: String,
        seeking: Boolean = false
    ) = MusicStateBuilder.Inputs(
        titulo = "",
        album = "",
        artistRaw = null,
        artista = "Radio",
        perfil = MusicManager.AppProfile(esRadio = true, esRadioNativa = true),
        packageName = "com.jancar.radio",
        reproduciendo = true,
        caratulaProcesada = null,
        appName = stationName.ifBlank { "Radio" },
        paqueteVisual = "com.jancar.radio",
        duracionRaw = 0L,
        posicion = 0L,
        playbackSpeed = 1f,
        positionUpdatedAtMs = 0L,
        perfilFallbackEsRadioNativa = true,
        nativeRadioStationName = stationName,
        nativeRadioFrequency = frequency,
        nativeRadioSeeking = seeking,
        playbackStatus = PlaybackStatus.PLAYING,
        metadataOrigin = MetadataOrigin.MEDIA_SESSION,
        shuffleOn = false,
        repeatMode = 0,
        soportaShuffle = false,
        soportaRepeat = false,
        soportaSeek = false
    )
}

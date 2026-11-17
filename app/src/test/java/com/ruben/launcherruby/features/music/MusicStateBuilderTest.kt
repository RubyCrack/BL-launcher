package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import org.junit.Assert.assertEquals
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28], application = android.app.Application::class)
class MusicStateBuilderTest {

    private val builder = MusicStateBuilder(RadioMetadataDetector())

    @Test fun profileSwitchClearsRetainedRadioArtworkAndMetadata() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = com.ruben.launcherruby.core.prefs.ProfilePrefsManager(context)
        prefs.setActiveProfile("RUBEN")
        val manager = MusicManager(context, prefs)
        try {
            val retained = MusicManager::class.java.getDeclaredField("stateBuilder").apply { isAccessible = true }
                .get(manager) as MusicStateBuilder
            val art = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
            val base = inputs("", "").copy(perfil = MusicAppProfile(esRadio = true, nombreMostrable = "Station"),
                perfilFallbackEsRadioNativa = false)
            retained.build(base.copy(artistRaw = "Artist - Song", caratulaProcesada = art))
            org.junit.Assert.assertSame(art, retained.build(base).caratula)
            prefs.setActiveProfile("PAPA")
            manager.synchronizeActiveProfile()
            val after = retained.build(base)
            org.junit.Assert.assertNull(after.caratula)
            assertEquals("Station", after.state.titulo)
            assertEquals(false, after.state.esCaratulaParaPalette)
            art.recycle()
        } finally { manager.liberar() }
    }

    @Test fun seekingRequiresAKnownDurationAndANonLiveProfile() {
        val base = inputs("", "").copy(perfil = null, soportaSeek = true)
        for (duration in listOf(-1L, 0L, 180_000L)) {
            for (ignoreDuration in listOf(false, true)) {
                val state = builder.build(base.copy(duracionRaw = duration,
                    perfil = MusicAppProfile(ignorarDuracion = ignoreDuration))).state
                assertEquals(duration > 0 && !ignoreDuration, state.soportaSeek)
            }
        }
        assertEquals(false, builder.build(base.copy(duracionRaw = 180_000, soportaSeek = false)).state.soportaSeek)
        assertEquals(false, builder.build(base.copy(perfil = MusicAppProfile(esRadio = true),
            duracionRaw = 180_000)).state.soportaSeek)
    }

    @Test fun identicalMetadataUsesTheCurrentNativeProfileInBothDirections() {
        val base = inputs("", "").copy(perfilFallbackEsRadioNativa = false)
        for (first in listOf(false, true)) {
            builder.reset()
            for (native in listOf(first, !first)) {
                val state = builder.build(base.copy(perfil = MusicAppProfile(esRadio = true, esRadioNativa = native))).state
                assertEquals(native, state.esRadioNativaSinCaratula)
            }
        }
    }

    @Test fun identicalMetadataUsesTheCurrentNativeFallbackInBothDirections() {
        val base = inputs("", "").copy(perfil = MusicAppProfile(esRadio = true))
        for (first in listOf(false, true)) {
            builder.reset()
            for (native in listOf(first, !first)) {
                assertEquals(native, builder.build(base.copy(perfilFallbackEsRadioNativa = native)).state.esRadioNativaSinCaratula)
            }
        }
    }

    @Test fun songInTitleReplacesThePreviousRadioSong() {
        val base = inputs("", "").copy(perfil = MusicAppProfile(esRadio = true), perfilFallbackEsRadioNativa = false)
        builder.build(base.copy(artista = "Old artist - Old song", artistRaw = "Old artist - Old song"))
        val state = builder.build(base.copy(titulo = "New artist - New song", artistRaw = "Radio")).state
        assertEquals("New song", state.titulo)
        assertEquals("New artist", state.artista)
        assertEquals(true, state.esCaratulaParaPalette)
        assertEquals(false, state.esRadioNativaSinCaratula)
    }

    @Test fun artistMetadataKeepsPriorityWhenBothFieldsContainASong() {
        val state = builder.build(inputs("", "").copy(titulo = "Other - Other song",
            artista = "Artist - Song", artistRaw = "Artist - Song")).state
        assertEquals("Song", state.titulo)
        assertEquals("Artist", state.artista)
    }

    @Test fun aDisplayFallbackWithASeparatorIsNotSongMetadata() {
        val state = builder.build(inputs("", "").copy(artista = "Radio - Example", artistRaw = null,
            perfil = MusicAppProfile(esRadio = true, nombreMostrable = "Radio - Example"),
            perfilFallbackEsRadioNativa = false)).state
        assertEquals("Radio - Example", state.titulo)
        assertEquals("", state.artista)
        assertEquals(false, state.esCaratulaParaPalette)
    }

    @Test fun aFrequencyRemainsNativeWhenTheProfileIsGeneric() {
        val base = inputs("", "").copy(titulo = "101.5 MHz", perfilFallbackEsRadioNativa = false)
        builder.build(base)
        val state = builder.build(base.copy(perfil = MusicAppProfile(esRadio = true))).state
        assertEquals(true, state.esRadioNativaSinCaratula)
        assertEquals("101.5", state.titulo)
    }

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
        perfil = MusicAppProfile(esRadio = true, esRadioNativa = true),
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

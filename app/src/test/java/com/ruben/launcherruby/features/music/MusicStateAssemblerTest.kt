package com.ruben.launcherruby.features.music

import android.media.session.PlaybackState
import android.support.v4.media.session.PlaybackStateCompat
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient.BtSnapshot
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient.RadioSnapshot
import org.junit.Assert.*
import org.junit.Test

class MusicStateAssemblerTest {
    private val assembler = MusicStateAssembler()
    private val source = MediaSourceResolver.Input(false, false, false, false, false)

    @Test fun sessionWithoutMetadataPreservesDefaultsAndTransportModes() {
        val bluetooth = BtSnapshot(a2dpConnected = true, musicTitle = "OEM", musicDurationMs = -1L)
        val input = assembler.sessionInput(
            null, null, source, bluetooth, null, { error("No label lookup for a missing profile") },
            PlaybackStateCompat.ACTION_SEEK_TO, PlaybackStateCompat.SHUFFLE_MODE_GROUP,
            PlaybackStateCompat.REPEAT_MODE_ONE, 123L
        )
        assertEquals(MusicPlaybackSnapshotResolver.Input(
            sourceInput = source,
            hasController = true,
            playbackState = PlaybackState.STATE_NONE,
            bluetoothConnected = true,
            mediaSessionMetadata = TrackMetadata(),
            oemBluetoothMetadata = TrackMetadata(title = "OEM", durationMs = 0L),
            originalArtistRaw = null,
            fallbackArtist = "",
            position = 0L,
            playbackSpeed = 0f,
            positionUpdatedAtMs = 0L,
            transportActions = PlaybackStateCompat.ACTION_SEEK_TO,
            shuffleMode = PlaybackStateCompat.SHUFFLE_MODE_GROUP,
            repeatMode = PlaybackStateCompat.REPEAT_MODE_ONE,
            nowMs = 123L
        ), input)
    }

    @Test fun namedProfileAvoidsApplicationLookupIncludingAnExplicitEmptyName() {
        listOf("Radio", "").forEach { name ->
            val input = assembler.sessionInput(
                null, null, source, BtSnapshot(), MusicAppProfile(esRadio = true, nombreMostrable = name),
                { error("An explicit profile name must win") }, 0L, null, null, 0L
            )
            assertEquals(name, input.fallbackArtist)
        }
    }

    @Test fun unnamedRadioUsesApplicationNameOnceWithoutRetainingTheCallback() {
        var reads = 0
        val input = assembler.sessionInput(
            null, null, source, BtSnapshot(), MusicAppProfile(esRadio = true),
            { reads++; "Radio OEM" }, 0L, null, null, 0L
        )
        assertEquals("Radio OEM", input.fallbackArtist)
        assertEquals(1, reads)
        assertTrue("The assembler must retain no inputs or callbacks", assembler.javaClass.declaredFields.isEmpty())
    }

    @Test fun unnamedMusicProfileDoesNotRequestApplicationName() {
        val input = assembler.sessionInput(
            null, null, source, BtSnapshot(), MusicAppProfile(),
            { error("Only unnamed radio profiles use an app label") }, 0L, null, null, 0L
        )
        assertEquals("", input.fallbackArtist)
    }

    @Test fun bluetoothWithoutControllerKeepsSourceAndConnectionIndependent() {
        listOf(true, false).forEach { active ->
            listOf(true, false, null).forEach { connected ->
                val input = assembler.bluetoothInput(active, BtSnapshot(
                    a2dpConnected = connected, musicTitle = "Track", musicArtist = "Artist",
                    musicAlbum = "Album", musicDurationMs = 456L
                ), 789L)
                assertEquals(MusicPlaybackSnapshotResolver.Input(
                    sourceInput = MediaSourceResolver.Input(false, active, false, true, false),
                    hasController = false,
                    playbackState = PlaybackState.STATE_NONE,
                    bluetoothConnected = connected,
                    mediaSessionMetadata = TrackMetadata(),
                    oemBluetoothMetadata = TrackMetadata("Track", "Artist", "Album", 456L),
                    originalArtistRaw = null,
                    fallbackArtist = "",
                    position = 0L,
                    playbackSpeed = 0f,
                    positionUpdatedAtMs = 0L,
                    transportActions = 0L,
                    shuffleMode = null,
                    repeatMode = null,
                    nowMs = 789L
                ), input)
            }
        }
    }

    @Test fun stateInputsKeepEveryResolvedPlaybackAndRadioField() {
        val profile = MusicAppProfile(esRadio = true)
        val snapshot = MusicPlaybackSnapshotResolver.Snapshot(
            metadata = TrackMetadata("Title", "Metadata artist", "Album", -1L),
            artistRaw = "Raw", artist = "Display artist", playing = true,
            playbackStatus = PlaybackStatus.BUFFERING, metadataOrigin = MetadataOrigin.MEDIA_SESSION,
            position = 12L, playbackSpeed = 1.5f, positionUpdatedAtMs = 34L,
            shuffleOn = true, repeatMode = PlaybackStateCompat.REPEAT_MODE_ALL,
            supportsShuffle = true, supportsRepeat = false, supportsSeek = true
        )
        val input = assembler.stateInputs(snapshot, profile, "proxy", null, "App", "radio", true,
            RadioSnapshot(freqRaw = 100_300, stationName = "Station", seeking = true))
        assertEquals(MusicStateBuilder.Inputs(
            titulo = "Title", album = "Album", artistRaw = "Raw", artista = "Display artist",
            perfil = profile, packageName = "proxy", reproduciendo = true, caratulaProcesada = null,
            appName = "App", paqueteVisual = "radio", duracionRaw = -1L, posicion = 12L,
            playbackSpeed = 1.5f, positionUpdatedAtMs = 34L, perfilFallbackEsRadioNativa = true,
            nativeRadioStationName = "Station", nativeRadioFrequency = "100.3 MHz", nativeRadioSeeking = true,
            playbackStatus = PlaybackStatus.BUFFERING, metadataOrigin = MetadataOrigin.MEDIA_SESSION,
            shuffleOn = true, repeatMode = PlaybackStateCompat.REPEAT_MODE_ALL,
            soportaShuffle = true, soportaRepeat = false, soportaSeek = true
        ), input)
        val withoutRadio = assembler.stateInputs(snapshot, null, "app", null, "App", "app", false, null)
        assertEquals("", withoutRadio.nativeRadioStationName)
        assertEquals("", withoutRadio.nativeRadioFrequency)
        assertFalse(withoutRadio.nativeRadioSeeking)
        assertFalse(withoutRadio.perfilFallbackEsRadioNativa)
    }

    @Test fun fallbackStateBuildersPreserveRadioAndBluetoothSemantics() {
        val radioState = assembler.nativeRadioFallbackState(
            radio = RadioSnapshot(freqRaw = 98_500, stationName = " ", seeking = true),
            packageName = "com.jancar.radio",
            revision = 7L
        )
        assertEquals(7L, radioState.playbackContextRevision)
        assertEquals("98.5 MHz", radioState.titulo)
        assertEquals("", radioState.artista)
        assertTrue(radioState.esRadio && radioState.esRadioNativaSinCaratula && radioState.radioSeeking)

        val btSnapshot = MusicPlaybackSnapshotResolver.Snapshot(
            metadata = TrackMetadata("Track", "Artist", "Album", -5L),
            artistRaw = "Artist",
            artist = "Artist",
            playing = true,
            playbackStatus = PlaybackStatus.PLAYING,
            metadataOrigin = MetadataOrigin.OEM_BLUETOOTH,
            position = 0L,
            playbackSpeed = 1f,
            positionUpdatedAtMs = 0L,
            shuffleOn = false,
            repeatMode = PlaybackStateCompat.REPEAT_MODE_NONE,
            supportsShuffle = false,
            supportsRepeat = false,
            supportsSeek = false
        )
        val btState = assembler.bluetoothFallbackState(
            snapshot = btSnapshot,
            bluetooth = BtSnapshot(connDeviceName = ""),
            packageName = "com.jancar.bluetooth",
            revision = 9L
        )
        assertEquals(9L, btState.playbackContextRevision)
        assertEquals("Bluetooth", btState.appName)
        assertEquals(0L, btState.duracion)
        assertTrue(btState.reproduciendo)
    }
}

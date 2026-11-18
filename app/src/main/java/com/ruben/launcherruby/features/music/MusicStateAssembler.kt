package com.ruben.launcherruby.features.music

import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.PlaybackState
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import com.ruben.launcherruby.features.music.queue.CurrentTrack
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient.BtSnapshot
import com.ruben.launcherruby.hardware.jancar.radio.JancarRadioClient.RadioSnapshot

/** Maps supplied metadata and snapshots; retains no state, callbacks or artwork. */
internal class MusicStateAssembler {
    fun sessionInput(
        metadata: MediaMetadata?,
        playback: PlaybackState?,
        source: MediaSourceResolver.Input,
        bluetooth: BtSnapshot,
        profile: MusicAppProfile?,
        applicationName: () -> String,
        transportActions: Long,
        shuffleMode: Int?,
        repeatMode: Int?,
        nowMs: Long
    ): MusicPlaybackSnapshotResolver.Input {
        // Read each Bundle string once; an empty ARTIST must not fall back to ALBUM_ARTIST.
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
        val albumArtist = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        return MusicPlaybackSnapshotResolver.Input(
            sourceInput = source,
            hasController = true,
            playbackState = playback?.state ?: PlaybackState.STATE_NONE,
            bluetoothConnected = bluetooth.a2dpConnected,
            mediaSessionMetadata = TrackMetadata(
                title = title,
                artist = artist ?: albumArtist.orEmpty(),
                album = album,
                durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            ),
            oemBluetoothMetadata = bluetooth.toTrackMetadata(),
            originalArtistRaw = artist,
            fallbackArtist = (artist ?: albumArtist.orEmpty()).ifEmpty {
                profile?.nombreMostrable ?: if (profile?.esRadio == true) applicationName() else ""
            },
            position = playback?.position ?: 0L,
            playbackSpeed = playback?.playbackSpeed ?: 0f,
            positionUpdatedAtMs = playback?.lastPositionUpdateTime ?: 0L,
            transportActions = transportActions,
            shuffleMode = shuffleMode,
            repeatMode = repeatMode,
            nowMs = nowMs
        )
    }

    fun bluetoothInput(
        sourceActive: Boolean,
        bluetooth: BtSnapshot,
        nowMs: Long
    ) = MusicPlaybackSnapshotResolver.Input(
        sourceInput = MediaSourceResolver.Input(
            radioSourceActive = false,
            bluetoothSourceActive = sourceActive,
            nativeRadioPackage = false,
            nativeBluetoothPackage = true,
            oemProxyPackage = false
        ),
        hasController = false,
        playbackState = PlaybackState.STATE_NONE,
        bluetoothConnected = bluetooth.a2dpConnected,
        mediaSessionMetadata = TrackMetadata(),
        oemBluetoothMetadata = bluetooth.toTrackMetadata(),
        originalArtistRaw = null,
        fallbackArtist = "",
        position = 0L,
        playbackSpeed = 0f,
        positionUpdatedAtMs = 0L,
        transportActions = 0L,
        shuffleMode = null,
        repeatMode = null,
        nowMs = nowMs
    )

    fun stateInputs(
        snapshot: MusicPlaybackSnapshotResolver.Snapshot,
        profile: MusicAppProfile?,
        packageName: String,
        artwork: Bitmap?,
        appName: String,
        visualPackage: String,
        fallbackNativeRadio: Boolean,
        nativeRadio: RadioSnapshot?
    ) = MusicStateBuilder.Inputs(
        titulo = snapshot.metadata.title,
        album = snapshot.metadata.album,
        artistRaw = snapshot.artistRaw,
        artista = snapshot.artist,
        perfil = profile,
        packageName = packageName,
        reproduciendo = snapshot.playing,
        caratulaProcesada = artwork,
        appName = appName,
        paqueteVisual = visualPackage,
        duracionRaw = snapshot.metadata.durationMs,
        posicion = snapshot.position,
        playbackSpeed = snapshot.playbackSpeed,
        positionUpdatedAtMs = snapshot.positionUpdatedAtMs,
        perfilFallbackEsRadioNativa = fallbackNativeRadio,
        nativeRadioStationName = nativeRadio?.stationName.orEmpty(),
        nativeRadioFrequency = nativeRadio?.fmFrequencyLabel.orEmpty(),
        nativeRadioSeeking = nativeRadio?.seeking == true,
        playbackStatus = snapshot.playbackStatus,
        metadataOrigin = snapshot.metadataOrigin,
        shuffleOn = snapshot.shuffleOn,
        repeatMode = snapshot.repeatMode,
        soportaShuffle = snapshot.supportsShuffle,
        soportaRepeat = snapshot.supportsRepeat,
        soportaSeek = snapshot.supportsSeek
    )

    fun currentTrack(metadata: MediaMetadata?, playback: PlaybackState?): CurrentTrack = CurrentTrack(
        activeQueueItemId = playback?.activeQueueItemId?.takeIf { it >= 0L },
        mediaId = metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty(),
        title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(),
        artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
    )

    fun nativeRadioFallbackState(
        radio: RadioSnapshot,
        packageName: String?,
        revision: Long
    ): MusicManager.MusicState {
        val station = radio.stationName.trim()
        val frequency = radio.fmFrequencyLabel
        return MusicManager.MusicState(
            playbackContextRevision = revision,
            paqueteApp = packageName.orEmpty(),
            appName = "Radio FM",
            reproduciendo = true,
            playbackStatus = PlaybackStatus.PLAYING,
            titulo = station.ifBlank { frequency.ifBlank { "Radio FM" } },
            artista = if (station.isNotBlank()) frequency else "",
            esRadio = true,
            esRadioNativaSinCaratula = true,
            esCaratulaParaPalette = false,
            frecuenciaRadio = frequency,
            radioSeeking = radio.seeking,
            radioUsesSkip = true
        )
    }

    fun bluetoothFallbackState(
        snapshot: MusicPlaybackSnapshotResolver.Snapshot,
        bluetooth: BtSnapshot,
        packageName: String,
        revision: Long
    ): MusicManager.MusicState {
        val track = snapshot.metadata
        val status = snapshot.playbackStatus
        return MusicManager.MusicState(
            playbackContextRevision = revision,
            titulo = track.title,
            artista = track.artist,
            album = track.album,
            reproduciendo = status == PlaybackStatus.PLAYING,
            paqueteApp = packageName,
            appName = bluetooth.connDeviceName.ifBlank { "Bluetooth" },
            duracion = track.durationMs.coerceAtLeast(0L),
            playbackStatus = status,
            metadataOrigin = snapshot.metadataOrigin
        )
    }

    private fun BtSnapshot.toTrackMetadata() = TrackMetadata(
        title = musicTitle,
        artist = musicArtist,
        album = musicAlbum,
        durationMs = musicDurationMs.coerceAtLeast(0L)
    )
}

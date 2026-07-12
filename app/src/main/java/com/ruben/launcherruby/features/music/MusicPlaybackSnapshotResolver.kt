package com.ruben.launcherruby.features.music

import android.support.v4.media.session.PlaybackStateCompat
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import com.ruben.launcherruby.features.music.session.MusicSessionStateResolver

internal class MusicPlaybackSnapshotResolver(bluetoothMetadataTtlMs: Long) {
    data class Input(
        val sourceInput: MediaSourceResolver.Input,
        val hasController: Boolean,
        val playbackState: Int,
        val bluetoothConnected: Boolean?,
        val mediaSessionMetadata: TrackMetadata,
        val oemBluetoothMetadata: TrackMetadata,
        val originalArtistRaw: String?,
        val fallbackArtist: String,
        val position: Long,
        val playbackSpeed: Float,
        val positionUpdatedAtMs: Long,
        val transportActions: Long,
        val shuffleMode: Int?,
        val repeatMode: Int?,
        val nowMs: Long
    )

    data class Snapshot(
        val metadata: TrackMetadata,
        val artistRaw: String?,
        val artist: String,
        val playing: Boolean,
        val playbackStatus: PlaybackStatus,
        val metadataOrigin: MetadataOrigin,
        val position: Long,
        val playbackSpeed: Float,
        val positionUpdatedAtMs: Long,
        val shuffleOn: Boolean,
        val repeatMode: Int,
        val supportsShuffle: Boolean,
        val supportsRepeat: Boolean,
        val supportsSeek: Boolean
    )

    private val sessionResolver = MusicSessionStateResolver(bluetoothMetadataTtlMs)

    fun resolve(input: Input): Snapshot {
        val resolved = sessionResolver.resolve(
            MusicSessionStateResolver.Input(
                sourceInput = input.sourceInput,
                hasController = input.hasController,
                playbackState = input.playbackState,
                bluetoothConnected = input.bluetoothConnected,
                mediaSessionMetadata = input.mediaSessionMetadata,
                oemBluetoothMetadata = input.oemBluetoothMetadata,
                nowMs = input.nowMs
            )
        )
        val metadata = resolved.metadata
        val playing = resolved.playbackStatus == PlaybackStatus.PLAYING ||
            resolved.playbackStatus == PlaybackStatus.BUFFERING
        val shuffleOn = input.shuffleMode == PlaybackStateCompat.SHUFFLE_MODE_ALL ||
            input.shuffleMode == PlaybackStateCompat.SHUFFLE_MODE_GROUP

        return Snapshot(
            metadata = metadata,
            artistRaw = metadata.artist.ifBlank { input.originalArtistRaw },
            artist = metadata.artist.ifBlank { input.fallbackArtist },
            playing = playing,
            playbackStatus = resolved.playbackStatus,
            metadataOrigin = resolved.metadataOrigin,
            position = input.position,
            playbackSpeed = input.playbackSpeed,
            positionUpdatedAtMs = input.positionUpdatedAtMs,
            shuffleOn = shuffleOn,
            repeatMode = input.repeatMode ?: PlaybackStateCompat.REPEAT_MODE_NONE,
            supportsShuffle = input.transportActions and PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE != 0L,
            supportsRepeat = input.transportActions and PlaybackStateCompat.ACTION_SET_REPEAT_MODE != 0L,
            supportsSeek = input.transportActions and PlaybackStateCompat.ACTION_SEEK_TO != 0L
        )
    }

    fun reset() = sessionResolver.reset()
}

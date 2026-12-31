package com.ruben.launcherruby.features.music

import android.support.v4.media.session.PlaybackStateCompat
import com.ruben.launcherruby.features.music.policy.BluetoothMetadataContinuity
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.PlaybackStatusResolver
import com.ruben.launcherruby.features.music.policy.ResolvedTrackMetadata
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import com.ruben.launcherruby.features.music.session.MediaSourceResolver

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

    private val bluetoothMetadata = BluetoothMetadataContinuity(bluetoothMetadataTtlMs)

    fun resolve(input: Input): Snapshot {
        val source = MediaSourceResolver.resolve(input.sourceInput)
        val resolvedMetadata = if (input.bluetoothConnected == false &&
            (source == MediaSourceResolver.Source.NATIVE_BLUETOOTH || input.sourceInput.nativeBluetoothPackage)
        ) {
            bluetoothMetadata.reset()
            ResolvedTrackMetadata()
        } else bluetoothMetadata.resolve(
            bluetoothActive = source == MediaSourceResolver.Source.NATIVE_BLUETOOTH,
            mediaSession = input.mediaSessionMetadata,
            oem = input.oemBluetoothMetadata,
            nowMs = input.nowMs
        )
        val bluetoothContext = source == MediaSourceResolver.Source.NATIVE_BLUETOOTH ||
            (input.sourceInput.nativeBluetoothPackage && input.bluetoothConnected == false)
        val playbackStatus = PlaybackStatusResolver.resolve(
            PlaybackStatusResolver.Input(
                hasController = input.hasController,
                playbackState = input.playbackState,
                nativeRadioActive = source == MediaSourceResolver.Source.NATIVE_RADIO,
                nativeBluetoothActive = bluetoothContext,
                bluetoothConnected = input.bluetoothConnected,
                hasMetadata = resolvedMetadata.metadata.hasDisplayText
            )
        )
        val metadata = resolvedMetadata.metadata
        val playing = playbackStatus == PlaybackStatus.PLAYING ||
            playbackStatus == PlaybackStatus.BUFFERING
        val shuffleOn = input.shuffleMode == PlaybackStateCompat.SHUFFLE_MODE_ALL ||
            input.shuffleMode == PlaybackStateCompat.SHUFFLE_MODE_GROUP

        return Snapshot(
            metadata = metadata,
            artistRaw = metadata.artist.ifBlank { input.originalArtistRaw },
            artist = metadata.artist.ifBlank { input.fallbackArtist },
            playing = playing,
            playbackStatus = playbackStatus,
            metadataOrigin = resolvedMetadata.origin,
            position = input.position,
            playbackSpeed = input.playbackSpeed,
            positionUpdatedAtMs = input.positionUpdatedAtMs,
            shuffleOn = shuffleOn,
            repeatMode = input.repeatMode ?: PlaybackStateCompat.REPEAT_MODE_NONE,
            supportsShuffle = input.shuffleMode != null &&
                input.transportActions and PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE != 0L,
            supportsRepeat = input.repeatMode != null &&
                input.transportActions and PlaybackStateCompat.ACTION_SET_REPEAT_MODE != 0L,
            supportsSeek = input.transportActions and PlaybackStateCompat.ACTION_SEEK_TO != 0L
        )
    }

    fun cachedBluetoothExpiry(snapshot: Snapshot): Long? =
        bluetoothMetadata.expiresAtMs.takeIf { snapshot.metadataOrigin == MetadataOrigin.CACHE }

    fun reset() = bluetoothMetadata.reset()
}

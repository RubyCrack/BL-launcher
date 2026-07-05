package com.ruben.launcherruby.features.music.session

import com.ruben.launcherruby.features.music.policy.BluetoothMetadataContinuity
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.PlaybackStatusResolver
import com.ruben.launcherruby.features.music.policy.TrackMetadata

/** Combines authoritative source, metadata continuity, and playback status for one session. */
class MusicSessionStateResolver(bluetoothMetadataTtlMs: Long) {
    data class Input(
        val sourceInput: MediaSourceResolver.Input,
        val hasController: Boolean,
        val playbackState: Int,
        val bluetoothConnected: Boolean?,
        val mediaSessionMetadata: TrackMetadata,
        val oemBluetoothMetadata: TrackMetadata,
        val nowMs: Long
    )

    data class Result(
        val source: MediaSourceResolver.Source,
        val metadata: TrackMetadata,
        val metadataOrigin: MetadataOrigin,
        val playbackStatus: PlaybackStatus
    )

    private val bluetoothMetadata = BluetoothMetadataContinuity(bluetoothMetadataTtlMs)

    fun resolve(input: Input): Result {
        val source = MediaSourceResolver.resolve(input.sourceInput)
        val resolvedMetadata = bluetoothMetadata.resolve(
            bluetoothActive = source == MediaSourceResolver.Source.NATIVE_BLUETOOTH,
            mediaSession = input.mediaSessionMetadata,
            oem = input.oemBluetoothMetadata,
            nowMs = input.nowMs
        )
        val bluetoothContext = source == MediaSourceResolver.Source.NATIVE_BLUETOOTH ||
            (input.sourceInput.nativeBluetoothPackage && input.bluetoothConnected == false)
        val status = PlaybackStatusResolver.resolve(
            PlaybackStatusResolver.Input(
                hasController = input.hasController,
                playbackState = input.playbackState,
                nativeRadioActive = source == MediaSourceResolver.Source.NATIVE_RADIO,
                nativeBluetoothActive = bluetoothContext,
                bluetoothConnected = input.bluetoothConnected,
                hasMetadata = resolvedMetadata.metadata.hasDisplayText
            )
        )
        return Result(
            source = source,
            metadata = resolvedMetadata.metadata,
            metadataOrigin = resolvedMetadata.origin,
            playbackStatus = status
        )
    }

    fun reset() = bluetoothMetadata.reset()
}

package com.ruben.launcherruby.features.music.policy

import android.media.session.PlaybackState

enum class PlaybackStatus { PLAYING, BUFFERING, PAUSED, DISCONNECTED, IDLE }

object PlaybackStatusResolver {

    data class Input(
        val hasController: Boolean,
        val playbackState: Int,
        val nativeRadioActive: Boolean,
        val nativeBluetoothActive: Boolean,
        val bluetoothConnected: Boolean?,
        val hasMetadata: Boolean
    )

    fun resolve(input: Input): PlaybackStatus {
        if (input.nativeRadioActive) return PlaybackStatus.PLAYING
        if (input.nativeBluetoothActive && input.bluetoothConnected == false) {
            return PlaybackStatus.DISCONNECTED
        }
        if (!input.hasController) {
            return if (input.nativeBluetoothActive && input.hasMetadata) {
                PlaybackStatus.PLAYING
            } else {
                PlaybackStatus.IDLE
            }
        }
        return when (input.playbackState) {
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING -> PlaybackStatus.BUFFERING
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING -> PlaybackStatus.PLAYING
            PlaybackState.STATE_PAUSED,
            PlaybackState.STATE_STOPPED -> PlaybackStatus.PAUSED
            PlaybackState.STATE_ERROR -> PlaybackStatus.DISCONNECTED
            else -> PlaybackStatus.IDLE
        }
    }
}

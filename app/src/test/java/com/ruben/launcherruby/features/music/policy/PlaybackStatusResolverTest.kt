package com.ruben.launcherruby.features.music.policy

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackStatusResolverTest {

    @Test fun nativeRadio_isPlayingEvenWhenProxyStateIsNone() {
        assertEquals(
            PlaybackStatus.PLAYING,
            PlaybackStatusResolver.resolve(input(nativeRadio = true))
        )
    }

    @Test fun bufferingState_isReportedSeparately() {
        assertEquals(
            PlaybackStatus.BUFFERING,
            PlaybackStatusResolver.resolve(input(hasController = true, state = PlaybackState.STATE_BUFFERING))
        )
    }

    @Test fun pausedState_isPaused() {
        assertEquals(
            PlaybackStatus.PAUSED,
            PlaybackStatusResolver.resolve(input(hasController = true, state = PlaybackState.STATE_PAUSED))
        )
    }

    @Test fun disconnectedBluetooth_isDisconnected() {
        assertEquals(
            PlaybackStatus.DISCONNECTED,
            PlaybackStatusResolver.resolve(input(bluetooth = true, bluetoothConnected = false))
        )
    }

    @Test fun connectedBluetoothWithOemMetadataAndNoSession_isPlaying() {
        assertEquals(
            PlaybackStatus.PLAYING,
            PlaybackStatusResolver.resolve(
                input(bluetooth = true, bluetoothConnected = true, hasMetadata = true)
            )
        )
    }

    private fun input(
        hasController: Boolean = false,
        state: Int = PlaybackState.STATE_NONE,
        nativeRadio: Boolean = false,
        bluetooth: Boolean = false,
        bluetoothConnected: Boolean? = null,
        hasMetadata: Boolean = false
    ) = PlaybackStatusResolver.Input(
        hasController = hasController,
        playbackState = state,
        nativeRadioActive = nativeRadio,
        nativeBluetoothActive = bluetooth,
        bluetoothConnected = bluetoothConnected,
        hasMetadata = hasMetadata
    )
}

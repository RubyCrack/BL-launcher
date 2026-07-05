package com.ruben.launcherruby.features.music.session

import android.media.session.PlaybackState
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicSessionStateResolverTest {

    private val resolver = MusicSessionStateResolver(bluetoothMetadataTtlMs = 5_000L)

    @Test fun nativeBluetooth_usesOemMetadataWhenSessionIsEmpty() {
        val result = resolver.resolve(
            input(
                bluetoothSource = true,
                proxyPackage = true,
                bluetoothConnected = true,
                oem = TrackMetadata(title = "OEM song", artist = "Artist")
            )
        )

        assertEquals(MediaSourceResolver.Source.NATIVE_BLUETOOTH, result.source)
        assertEquals("OEM song", result.metadata.title)
        assertEquals(MetadataOrigin.OEM_BLUETOOTH, result.metadataOrigin)
        assertEquals(PlaybackStatus.PLAYING, result.playbackStatus)
    }

    @Test fun disconnectedNativeBluetoothPackage_reportsDisconnectedWithoutActiveSource() {
        val result = resolver.resolve(
            input(nativeBluetoothPackage = true, bluetoothConnected = false)
        )

        assertEquals(PlaybackStatus.DISCONNECTED, result.playbackStatus)
    }

    @Test fun nativeRadioProxy_isPlayingDespiteEmptyProxyState() {
        val result = resolver.resolve(input(radioSource = true, proxyPackage = true))

        assertEquals(MediaSourceResolver.Source.NATIVE_RADIO, result.source)
        assertEquals(PlaybackStatus.PLAYING, result.playbackStatus)
    }

    private fun input(
        radioSource: Boolean = false,
        bluetoothSource: Boolean = false,
        nativeBluetoothPackage: Boolean = false,
        proxyPackage: Boolean = false,
        bluetoothConnected: Boolean? = null,
        oem: TrackMetadata = TrackMetadata()
    ) = MusicSessionStateResolver.Input(
        sourceInput = MediaSourceResolver.Input(
            radioSourceActive = radioSource,
            bluetoothSourceActive = bluetoothSource,
            nativeRadioPackage = false,
            nativeBluetoothPackage = nativeBluetoothPackage,
            oemProxyPackage = proxyPackage
        ),
        hasController = false,
        playbackState = PlaybackState.STATE_NONE,
        bluetoothConnected = bluetoothConnected,
        mediaSessionMetadata = TrackMetadata(),
        oemBluetoothMetadata = oem,
        nowMs = 1_000L
    )
}

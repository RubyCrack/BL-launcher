package com.ruben.launcherruby.features.music

import android.media.session.PlaybackState
import android.support.v4.media.session.PlaybackStateCompat
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPlaybackSnapshotResolverTest {

    private val resolver = MusicPlaybackSnapshotResolver(bluetoothMetadataTtlMs = 5_000L)

    @Test
    fun nativeBluetooth_resolvesOemMetadataAndPlayingStatus() {
        val snapshot = resolver.resolve(
            input(
                sourceInput = source(bluetooth = true, proxy = true),
                hasController = false,
                bluetoothConnected = true,
                oemMetadata = TrackMetadata(title = "OEM song", artist = "OEM artist")
            )
        )

        assertEquals("OEM song", snapshot.metadata.title)
        assertEquals("OEM artist", snapshot.artist)
        assertEquals(MetadataOrigin.OEM_BLUETOOTH, snapshot.metadataOrigin)
        assertEquals(PlaybackStatus.PLAYING, snapshot.playbackStatus)
        assertTrue(snapshot.playing)
    }

    @Test
    fun bluetoothGapExpiresAtOriginalDeadlineAndDisconnectClearsMetadata() {
        val connected = input(
            sourceInput = source(bluetooth = true, proxy = true),
            hasController = false,
            bluetoothConnected = true
        )
        val withTrack = connected.copy(oemBluetoothMetadata = TrackMetadata(title = "Last track"))
        resolver.resolve(withTrack)
        val cached = resolver.resolve(connected.copy(nowMs = 5_999L))
        assertEquals(MetadataOrigin.CACHE, cached.metadataOrigin)
        assertEquals(6_000L, resolver.cachedBluetoothExpiry(cached))
        assertEquals(PlaybackStatus.IDLE, resolver.resolve(connected.copy(nowMs = 6_000L)).playbackStatus)

        resolver.resolve(withTrack)
        val disconnected = resolver.resolve(withTrack.copy(bluetoothConnected = false))
        assertEquals(PlaybackStatus.DISCONNECTED, disconnected.playbackStatus)
        assertEquals(TrackMetadata(), disconnected.metadata)
        assertEquals(PlaybackStatus.IDLE, resolver.resolve(connected).playbackStatus)
    }

    @Test
    fun emptyResolvedArtist_usesFallbackButPreservesRawArtist() {
        val snapshot = resolver.resolve(
            input(originalArtistRaw = "", fallbackArtist = "Radio")
        )

        assertEquals("Radio", snapshot.artist)
        assertEquals("", snapshot.artistRaw)
    }

    @Test
    fun transportActions_areMappedIntoUiCapabilities() {
        val actions = PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE or
            PlaybackStateCompat.ACTION_SET_REPEAT_MODE or
            PlaybackStateCompat.ACTION_SEEK_TO
        val snapshot = resolver.resolve(
            input(
                transportActions = actions,
                shuffleMode = PlaybackStateCompat.SHUFFLE_MODE_GROUP,
                repeatMode = PlaybackStateCompat.REPEAT_MODE_ONE
            )
        )

        assertTrue(snapshot.shuffleOn)
        assertEquals(PlaybackStateCompat.REPEAT_MODE_ONE, snapshot.repeatMode)
        assertTrue(snapshot.supportsShuffle)
        assertTrue(snapshot.supportsRepeat)
        assertTrue(snapshot.supportsSeek)
    }

    @Test
    fun missingShuffleOrRepeatState_disablesModeSupportDespiteActionBits() {
        val actions = PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE or
            PlaybackStateCompat.ACTION_SET_REPEAT_MODE or
            PlaybackStateCompat.ACTION_SEEK_TO
        val snapshot = resolver.resolve(
            input(
                transportActions = actions,
                shuffleMode = null,
                repeatMode = null
            )
        )

        assertFalse(snapshot.supportsShuffle)
        assertFalse(snapshot.supportsRepeat)
        assertTrue(snapshot.supportsSeek)
    }

    @Test
    fun idleSession_isNotPlayingAndKeepsPositionData() {
        val snapshot = resolver.resolve(
            input(position = 4_000L, playbackSpeed = 1f, positionUpdatedAtMs = 3_000L)
        )

        assertFalse(snapshot.playing)
        assertEquals(4_000L, snapshot.position)
        assertEquals(1f, snapshot.playbackSpeed)
        assertEquals(3_000L, snapshot.positionUpdatedAtMs)
    }

    @Test
    fun disconnectedNativeBluetoothPackage_reportsDisconnectedWithoutActiveSource() {
        val snapshot = resolver.resolve(
            input(
                sourceInput = MediaSourceResolver.Input(
                    radioSourceActive = false,
                    bluetoothSourceActive = false,
                    nativeRadioPackage = false,
                    nativeBluetoothPackage = true,
                    oemProxyPackage = false
                ),
                hasController = false,
                bluetoothConnected = false
            )
        )

        assertEquals(PlaybackStatus.DISCONNECTED, snapshot.playbackStatus)
        assertFalse(snapshot.playing)
    }

    @Test
    fun nativeRadioProxy_isPlayingDespiteEmptyProxyState() {
        val snapshot = resolver.resolve(
            input(
                sourceInput = MediaSourceResolver.Input(
                    radioSourceActive = true,
                    bluetoothSourceActive = false,
                    nativeRadioPackage = false,
                    nativeBluetoothPackage = false,
                    oemProxyPackage = true
                ),
                hasController = false
            )
        )

        assertEquals(PlaybackStatus.PLAYING, snapshot.playbackStatus)
        assertTrue(snapshot.playing)
    }

    private fun input(
        sourceInput: MediaSourceResolver.Input = source(),
        hasController: Boolean = true,
        bluetoothConnected: Boolean? = null,
        oemMetadata: TrackMetadata = TrackMetadata(),
        originalArtistRaw: String? = null,
        fallbackArtist: String = "",
        transportActions: Long = 0L,
        shuffleMode: Int? = null,
        repeatMode: Int? = null,
        position: Long = 0L,
        playbackSpeed: Float = 0f,
        positionUpdatedAtMs: Long = 0L
    ) = MusicPlaybackSnapshotResolver.Input(
        sourceInput = sourceInput,
        hasController = hasController,
        playbackState = PlaybackState.STATE_NONE,
        bluetoothConnected = bluetoothConnected,
        mediaSessionMetadata = TrackMetadata(),
        oemBluetoothMetadata = oemMetadata,
        originalArtistRaw = originalArtistRaw,
        fallbackArtist = fallbackArtist,
        position = position,
        playbackSpeed = playbackSpeed,
        positionUpdatedAtMs = positionUpdatedAtMs,
        transportActions = transportActions,
        shuffleMode = shuffleMode,
        repeatMode = repeatMode,
        nowMs = 1_000L
    )

    private fun source(
        bluetooth: Boolean = false,
        proxy: Boolean = false
    ) = MediaSourceResolver.Input(
        radioSourceActive = false,
        bluetoothSourceActive = bluetooth,
        nativeRadioPackage = false,
        nativeBluetoothPackage = false,
        oemProxyPackage = proxy
    )
}

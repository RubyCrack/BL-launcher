package com.ruben.launcherruby.features.music

import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.support.v4.media.session.PlaybackStateCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruben.launcherruby.features.music.policy.TrackMetadata
import com.ruben.launcherruby.features.music.session.MediaSourceResolver
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient.BtSnapshot
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MusicStateAssemblerRuntimeTest {
    private val assembler = MusicStateAssembler()
    private val source = MediaSourceResolver.Input(false, false, false, false, false)

    @Test fun realPlatformSnapshotsKeepEverySessionAndTransportValue() {
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Title")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Artist")
            .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, "Album artist")
            .putString(MediaMetadata.METADATA_KEY_ALBUM, "Album")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, -123L)
            .build()
        val playback = PlaybackState.Builder()
            .setState(PlaybackState.STATE_BUFFERING, 456L, 1.25f, 789L)
            .setActions(PlaybackState.ACTION_PLAY)
            .build()
        val input = assembler.sessionInput(
            metadata, playback, source,
            BtSnapshot(a2dpConnected = false, musicTitle = "OEM", musicDurationMs = -1L),
            MusicAppProfile(nombreMostrable = "Fallback"), { error("Artist already present") },
            PlaybackStateCompat.ACTION_SEEK_TO, PlaybackStateCompat.SHUFFLE_MODE_GROUP,
            PlaybackStateCompat.REPEAT_MODE_ONE, 1_000L
        )
        assertEquals(MusicPlaybackSnapshotResolver.Input(
            sourceInput = source, hasController = true, playbackState = PlaybackState.STATE_BUFFERING,
            bluetoothConnected = false,
            mediaSessionMetadata = TrackMetadata("Title", "Artist", "Album", -123L),
            oemBluetoothMetadata = TrackMetadata(title = "OEM", durationMs = 0L),
            originalArtistRaw = "Artist", fallbackArtist = "Artist",
            position = 456L, playbackSpeed = 1.25f, positionUpdatedAtMs = 789L,
            transportActions = PlaybackStateCompat.ACTION_SEEK_TO,
            shuffleMode = PlaybackStateCompat.SHUFFLE_MODE_GROUP,
            repeatMode = PlaybackStateCompat.REPEAT_MODE_ONE, nowMs = 1_000L
        ), input)
    }

    @Test fun absentArtistUsesAlbumArtistButExplicitEmptyArtistUsesProfile() {
        listOf(null, "", "Artist").forEach { artist ->
            val metadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, "Album artist")
                .apply { if (artist != null) putString(MediaMetadata.METADATA_KEY_ARTIST, artist) }
                .build()
            val input = assembler.sessionInput(
                metadata, null, source, BtSnapshot(), MusicAppProfile(nombreMostrable = "Profile"),
                { error("Profile must win") }, 0L, null, null, 0L
            )
            assertEquals(artist, input.originalArtistRaw)
            assertEquals(artist ?: "Album artist", input.mediaSessionMetadata.artist)
            assertEquals(when (artist) { null -> "Album artist"; "" -> "Profile"; else -> artist },
                input.fallbackArtist)
        }
    }
}

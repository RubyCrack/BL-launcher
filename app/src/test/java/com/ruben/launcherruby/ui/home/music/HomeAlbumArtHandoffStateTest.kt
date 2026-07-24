package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumArtHandoffStateTest {

    @Test fun packageChange_invalidatesPreviousSnapshotRequest() {
        val state = HomeAlbumArtHandoffState()
        val old = state.activate(AlbumArtSnapshotKey("RUBEN", "com.spotify.music"))

        state.activate(AlbumArtSnapshotKey("RUBEN", "deezer.android.app"))

        assertFalse(state.accepts(old))
    }

    @Test fun profileChange_invalidatesPreviousSnapshotRequest() {
        val state = HomeAlbumArtHandoffState()
        val old = state.activate(AlbumArtSnapshotKey("RUBEN", "com.spotify.music"))

        state.activate(AlbumArtSnapshotKey("PAPA", "com.spotify.music"))

        assertFalse(state.accepts(old))
    }

    @Test fun realArtworkArrival_invalidatesSnapshotRequestInFlight() {
        val state = HomeAlbumArtHandoffState()
        val request = state.activate(AlbumArtSnapshotKey("RUBEN", "com.spotify.music"))

        state.onRealArtwork()

        assertFalse(state.accepts(request))
    }

    @Test fun explicitInvalidation_rejectsRequestWithoutChangingActiveKey() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val request = state.activate(key)

        state.invalidateSnapshotRequests()

        assertEquals(key, state.activeKey)
        assertFalse(state.accepts(request))
    }

    @Test fun initialPlayingState_doesNotRequestFallbackRearm() {
        val state = HomeAlbumArtHandoffState()

        assertFalse(state.onPlaybackChanged(isPlaying = true))
    }

    @Test fun onlyPausedToPlayingTransition_requestsFallbackRearm() {
        val state = HomeAlbumArtHandoffState()

        assertFalse(state.onPlaybackChanged(isPlaying = false))
        assertFalse(state.onPlaybackChanged(isPlaying = false))
        assertTrue(state.onPlaybackChanged(isPlaying = true))
        assertFalse(state.onPlaybackChanged(isPlaying = true))
        assertFalse(state.onPlaybackChanged(isPlaying = false))
    }

    @Test fun currentRequest_isAcceptedAndTracksActiveKey() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")

        val request = state.activate(key)

        assertEquals(key, state.activeKey)
        assertTrue(state.accepts(request))
    }
}

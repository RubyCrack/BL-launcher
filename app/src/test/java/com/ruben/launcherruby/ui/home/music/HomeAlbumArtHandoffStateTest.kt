package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicArtworkSource
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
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

    @Test fun publicationTransition_tracksPlaybackChangesWithoutRearmingReplays() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val pausedSource = source(revision = 1L)

        val initial = state.onPublication(pausedSource, key, PlaybackStatus.PAUSED)!!
        val replay = state.onPublication(pausedSource, key, PlaybackStatus.PAUSED)!!
        val resumed = state.onPublication(
            source(revision = 2L),
            key,
            PlaybackStatus.PLAYING
        )!!

        assertTrue(initial.playbackStatusChanged)
        assertTrue(replay.isReplay)
        assertFalse(replay.playbackStatusChanged)
        assertTrue(resumed.playbackStatusChanged)
        assertFalse(resumed.trackChanged)
    }

    @Test fun currentRequest_isAcceptedAndTracksActiveKey() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")

        val request = state.activate(key)

        assertEquals(key, state.activeKey)
        assertTrue(state.accepts(request))
    }

    @Test fun staleArtworkPublication_isRejectedAfterNewerRevision() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val newer = source(revision = 8L, title = "Current")
        val stale = source(revision = 7L, title = "Old")

        assertTrue(state.onPublication(newer, key, PlaybackStatus.PLAYING) != null)

        assertEquals(null, state.onPublication(stale, key, PlaybackStatus.PLAYING))
    }

    @Test fun realNullRealInterleaving_tracksArtworkPresenceWithoutTrackChange() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")

        state.onPublication(
            source(revision = 1L),
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true
        )
        val missing = state.onPublication(
            source(revision = 2L),
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = false
        )!!
        val restored = state.onPublication(
            source(revision = 3L),
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true
        )!!

        assertFalse(missing.trackChanged)
        assertTrue(missing.artworkPresenceChanged)
        assertFalse(restored.trackChanged)
        assertTrue(restored.artworkPresenceChanged)
    }

    @Test fun packageChange_makesPreviousPublicationTokenStale() {
        val state = HomeAlbumArtHandoffState()
        val spotifyKey = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val spotify = state.onPublication(
            source(revision = 1L, packageName = "com.spotify.music"),
            spotifyKey,
            PlaybackStatus.PLAYING
        )!!.token

        state.onPublication(
            source(revision = 2L, packageName = "deezer.android.app"),
            AlbumArtSnapshotKey("RUBEN", "deezer.android.app"),
            PlaybackStatus.PLAYING
        )

        assertFalse(state.isCurrent(spotify))
    }

    @Test fun profileChange_makesPreviousPublicationAndSnapshotTokensStale() {
        val state = HomeAlbumArtHandoffState()
        val rubenKey = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val source = source(revision = 1L)
        val rubenPublication = state.onPublication(
            source,
            rubenKey,
            PlaybackStatus.PAUSED
        )!!.token
        val rubenSnapshot = state.activate(rubenKey)

        state.onPublication(
            source,
            AlbumArtSnapshotKey("PAPA", "com.spotify.music"),
            PlaybackStatus.PAUSED
        )

        assertFalse(state.isCurrent(rubenPublication))
        assertFalse(state.accepts(rubenSnapshot))
    }

    @Test fun radioIconToMusic_clearsVisibleIconEvenWhenPackageKeyIsUnchanged() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.jancar.radio")

        assertTrue(
            HomeAlbumArtTransitionPolicy.shouldClearVisible(
                previousKey = key,
                nextKey = key,
                visibleOwnership = HomeAlbumArtOwnership.RADIO,
                nextUsesRadioIcon = false
            )
        )
    }

    @Test fun musicHandoff_keepsMusicalArtworkWhenPackageKeyIsUnchanged() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")

        assertFalse(
            HomeAlbumArtTransitionPolicy.shouldClearVisible(
                previousKey = key,
                nextKey = key,
                visibleOwnership = HomeAlbumArtOwnership.MUSIC,
                nextUsesRadioIcon = false
            )
        )
    }

    @Test fun nullArtwork_doesNotAdvanceAcceptedTitleForLaterCrossfade() {
        val titles = HomeAcceptedArtworkTitleState()

        assertTrue(titles.onArtwork("First", acceptedRealArtwork = true))
        assertFalse(titles.onArtwork("Second", acceptedRealArtwork = false))
        assertTrue(titles.onArtwork("Second", acceptedRealArtwork = true))
    }

    private fun source(
        revision: Long,
        packageName: String = "com.spotify.music",
        title: String = "Track"
    ) = MusicArtworkSource(
        packageName = packageName,
        title = title,
        artist = "Artist",
        album = "Album",
        revision = revision
    )
}

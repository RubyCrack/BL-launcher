package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicArtworkSource
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumArtHandoffStateTest {

    @Test fun trustedTrackIdSurvivesLabelCorrectionButDistinguishesMatchingLabels() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "player")
        val first = MusicArtworkSource(packageName = "player", title = "Song", mediaId = "one", revision = 1)
        state.onPublication(first, key, PlaybackStatus.PLAYING)
        val corrected = first.copy(title = "Corrected", revision = 2)
        assertFalse(state.onPublication(corrected, key, PlaybackStatus.PLAYING)!!.trackChanged)
        val next = corrected.copy(mediaId = "two", revision = 3)
        assertTrue(state.onPublication(next, key, PlaybackStatus.PLAYING)!!.trackChanged)
    }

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
            pausedSource,
            key,
            PlaybackStatus.PLAYING
        )!!

        assertTrue(initial.playbackStatusChanged)
        assertTrue(replay.isReplay)
        assertFalse(replay.playbackStatusChanged)
        assertTrue(resumed.playbackStatusChanged)
        assertFalse(resumed.trackChanged)
    }

    @Test fun discardedPresentationRebuildsOnceWithoutAcceptingOlderPublications() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val current = source(revision = 2L)
        state.onPublication(current, key, PlaybackStatus.PLAYING, hasRealArtwork = true)
        state.discardPresentation()
        assertNull(state.onPublication(source(revision = 1L), key, PlaybackStatus.PLAYING))
        val restored = state.onPublication(current, key, PlaybackStatus.PLAYING, hasRealArtwork = true)!!
        assertTrue(restored.presentationDiscarded)
        assertFalse(restored.trackChanged)
        assertFalse(restored.isReplay)
        assertTrue(state.onPublication(current, key, PlaybackStatus.PLAYING, hasRealArtwork = true)!!.isReplay)
    }

    @Test fun identicalIdlePublication_isReplay() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val idleSource = source(revision = 1L)
        val renderSignature = HomeAlbumArtRenderSignature(
            usesRadioIcon = false,
            esCaratulaParaPalette = true
        )

        state.onPublication(
            idleSource,
            key,
            PlaybackStatus.IDLE,
            renderSignature = renderSignature
        )
        val replay = state.onPublication(
            idleSource,
            key,
            PlaybackStatus.IDLE,
            renderSignature = renderSignature
        )!!

        assertTrue(replay.isReplay)
        assertFalse(replay.playbackStatusChanged)
        assertFalse(replay.trackChanged)
        assertFalse(replay.renderSignatureChanged)
    }

    @Test fun samePublicationWithChangedRadioIconMode_isNotReplay() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.jancar.radio")
        val source = source(revision = 1L, packageName = "com.jancar.radio")

        state.onPublication(
            source,
            key,
            PlaybackStatus.IDLE,
            renderSignature = HomeAlbumArtRenderSignature(
                usesRadioIcon = false,
                esCaratulaParaPalette = false
            )
        )
        val changed = state.onPublication(
            source,
            key,
            PlaybackStatus.IDLE,
            renderSignature = HomeAlbumArtRenderSignature(
                usesRadioIcon = true,
                esCaratulaParaPalette = false
            )
        )!!

        assertFalse(changed.isReplay)
        assertTrue(changed.renderSignatureChanged)
    }

    @Test fun samePublicationWithChangedPaletteMode_isNotReplay() {
        val state = HomeAlbumArtHandoffState()
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val source = source(revision = 1L)

        state.onPublication(
            source,
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true,
            renderSignature = HomeAlbumArtRenderSignature(
                usesRadioIcon = false,
                esCaratulaParaPalette = false
            )
        )
        val changed = state.onPublication(
            source,
            key,
            PlaybackStatus.PLAYING,
            hasRealArtwork = true,
            renderSignature = HomeAlbumArtRenderSignature(
                usesRadioIcon = false,
                esCaratulaParaPalette = true
            )
        )!!

        assertFalse(changed.isReplay)
        assertTrue(changed.renderSignatureChanged)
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

    @Test fun nullArtwork_doesNotAdvanceAcceptedTrackForLaterCrossfade() {
        val tracks = HomeAcceptedArtworkTrackState()

        assertTrue(tracks.onArtwork(source(1L, title = "First"), acceptedRealArtwork = true))
        assertFalse(tracks.onArtwork(source(2L, title = "Second"), acceptedRealArtwork = false))
        assertTrue(tracks.onArtwork(source(3L, title = "Second"), acceptedRealArtwork = true))
    }

    @Test fun sameTitleWithDifferentSourceArtistOrAlbum_isANewTrackForCrossfade() {
        val original = source(
            revision = 1L,
            title = "Intro",
            artist = "Artist A",
            album = "Album A"
        )
        val changes = listOf(
            original.copy(packageName = "deezer.android.app", revision = 2L),
            original.copy(artist = "Artist B", revision = 2L),
            original.copy(album = "Album B", revision = 2L)
        )

        changes.forEach { changed ->
            val tracks = HomeAcceptedArtworkTrackState()
            assertTrue(tracks.onArtwork(original, acceptedRealArtwork = true))
            assertTrue(tracks.onArtwork(changed, acceptedRealArtwork = true))
        }
    }

    @Test fun pausedHandoff_preservesAbsoluteDeadlineOnResume() {
        val deadline = HomeAlbumArtDeadlineState()

        assertEquals(
            8_000L,
            deadline.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.PLAYING,
                nowMs = 1_000L,
                restart = true
            )
        )
        assertEquals(
            null,
            deadline.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.PAUSED,
                nowMs = 4_000L,
                restart = false
            )
        )
        assertEquals(
            2_500L,
            deadline.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.PLAYING,
                nowMs = 6_500L,
                restart = false
            )
        )
    }

    @Test fun handoffExpiredWhilePaused_resumesWithNoRemainingDelay() {
        val deadline = HomeAlbumArtDeadlineState()
        deadline.nextDelay(true, PlaybackStatus.PLAYING, nowMs = 1_000L, restart = true)
        deadline.nextDelay(true, PlaybackStatus.PAUSED, nowMs = 4_000L, restart = false)

        assertEquals(
            0L,
            deadline.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.PLAYING,
                nowMs = 10_000L,
                restart = false
            )
        )
    }

    @Test fun repeatedIdleCheck_doesNotRearmDeadline() {
        val deadline = HomeAlbumArtDeadlineState()

        assertEquals(
            1_500L,
            deadline.nextDelay(true, PlaybackStatus.IDLE, nowMs = 1_000L, restart = true)
        )
        assertEquals(
            1_000L,
            deadline.nextDelay(true, PlaybackStatus.IDLE, nowMs = 1_500L, restart = false)
        )
    }

    @Test fun realArtworkIdleDeadline_survivesPauseAndRearmsOnResume() {
        val fallback = HomeAlbumArtFallbackLifecycleState(initiallyResumed = true)

        assertEquals(
            1_500L,
            fallback.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.IDLE,
                nowMs = 1_000L,
                restart = true
            )
        )

        fallback.pause()

        assertNull(
            fallback.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.IDLE,
                nowMs = 1_200L,
                restart = false
            )
        )
        assertFalse(fallback.canDeliver)

        fallback.resume()

        assertEquals(
            1_000L,
            fallback.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.IDLE,
                nowMs = 1_500L,
                restart = false
            )
        )
    }

    @Test fun realArtworkPlayingOrBufferingResume_doesNotRequireFallbackRearm() {
        val fallback = HomeAlbumArtFallbackLifecycleState(initiallyResumed = true)

        assertFalse(
            fallback.shouldRearmOnResume(
                hasRealArtwork = true,
                playbackStatus = PlaybackStatus.PLAYING
            )
        )
        assertFalse(
            fallback.shouldRearmOnResume(
                hasRealArtwork = true,
                playbackStatus = PlaybackStatus.BUFFERING
            )
        )
        assertTrue(
            fallback.shouldRearmOnResume(
                hasRealArtwork = false,
                playbackStatus = PlaybackStatus.PLAYING
            )
        )
        assertTrue(
            fallback.shouldRearmOnResume(
                hasRealArtwork = true,
                playbackStatus = PlaybackStatus.IDLE
            )
        )
    }

    @Test fun pausedPublication_cannotScheduleOrDeliverFallback() {
        val fallback = HomeAlbumArtFallbackLifecycleState(initiallyResumed = true)
        fallback.pause()

        assertNull(
            fallback.nextDelay(
                hasVisibleArtwork = false,
                playbackStatus = PlaybackStatus.PLAYING,
                nowMs = 1_000L,
                restart = true
            )
        )
        assertFalse(fallback.canDeliver)
    }

    @Test fun pausedNewHandoff_replacesPreviousDeadlineWithoutScheduling() {
        val fallback = HomeAlbumArtFallbackLifecycleState(initiallyResumed = true)
        assertEquals(
            1_500L,
            fallback.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.IDLE,
                nowMs = 1_000L,
                restart = true
            )
        )
        fallback.pause()

        assertNull(
            fallback.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.PLAYING,
                nowMs = 1_200L,
                restart = true
            )
        )

        fallback.resume()

        assertEquals(
            7_200L,
            fallback.nextDelay(
                hasVisibleArtwork = true,
                playbackStatus = PlaybackStatus.PLAYING,
                nowMs = 2_000L,
                restart = false
            )
        )
    }

    @Test fun failedWrite_canRetrySameBitmap() {
        val writes = HomeAlbumArtSnapshotWriteState()
        val candidate = snapshotWrite()
        val reservation = writes.begin(candidate)

        assertNotNull(reservation)
        writes.complete(reservation!!, success = false)

        assertNotNull(writes.begin(candidate))
    }

    @Test fun completedWrite_deduplicatesSameBitmap() {
        val writes = HomeAlbumArtSnapshotWriteState()
        val candidate = snapshotWrite()
        val reservation = writes.begin(candidate)

        assertNotNull(reservation)
        writes.complete(reservation!!, success = true)

        assertNull(writes.begin(candidate))
    }

    @Test fun staleCompletion_doesNotClearNewerInFlightWrite() {
        val writes = HomeAlbumArtSnapshotWriteState()
        val older = snapshotWrite(bitmapIdentity = 12)
        val newer = snapshotWrite(bitmapIdentity = 13)
        val olderReservation = writes.begin(older)
        val newerReservation = writes.begin(newer)

        assertNotNull(olderReservation)
        assertNotNull(newerReservation)
        writes.complete(olderReservation!!, success = false)

        assertNull(writes.begin(newer))
        writes.complete(newerReservation!!, success = false)
        assertNotNull(writes.begin(newer))
    }

    @Test fun staleEqualWriteCompletionAfterTrim_doesNotClearReplacement() {
        val writes = HomeAlbumArtSnapshotWriteState()
        val oldWrite = snapshotWrite()
        val equalReplacement = snapshotWrite()
        val oldReservation = writes.begin(oldWrite)

        assertNotNull(oldReservation)
        writes.onTrimMemory()
        val replacementReservation = writes.begin(equalReplacement)
        assertNotNull(replacementReservation)
        writes.complete(oldReservation!!, success = false)

        assertNull(writes.begin(equalReplacement))
    }

    @Test fun trimMemory_forgetsInFlightWriteButKeepsCompletedWrite() {
        val writes = HomeAlbumArtSnapshotWriteState()
        val completed = snapshotWrite(bitmapIdentity = 12)
        val inFlight = snapshotWrite(bitmapIdentity = 13)
        val completedReservation = writes.begin(completed)

        assertNotNull(completedReservation)
        writes.complete(completedReservation!!, success = true)
        assertNotNull(writes.begin(inFlight))

        writes.onTrimMemory()

        assertNull(writes.begin(completed))
        assertNotNull(writes.begin(inFlight))
    }

    private fun snapshotWrite(
        bitmapIdentity: Int = 12,
        bitmapGeneration: Int = 7
    ) = HomeAlbumArtSnapshotWrite(
        key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music"),
        bitmapIdentity = bitmapIdentity,
        bitmapGeneration = bitmapGeneration
    )

    private fun source(
        revision: Long,
        packageName: String = "com.spotify.music",
        title: String = "Track",
        artist: String = "Artist",
        album: String = "Album"
    ) = MusicArtworkSource(
        packageName = packageName,
        title = title,
        artist = artist,
        album = album,
        revision = revision
    )
}

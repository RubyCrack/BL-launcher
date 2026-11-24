package com.ruben.launcherruby.features.music.artwork

import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.features.music.policy.PlaybackStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumArtSnapshotPolicyTest {

    @Test fun snapshotKey_equalityUsesNormalizedProfileAndPackage() {
        assertEquals(
            AlbumArtSnapshotKey(" RUBEN ", " COM.SPOTIFY.MUSIC "),
            AlbumArtSnapshotKey("ruben", "com.spotify.music")
        )
    }

    @Test fun snapshotWithinThirtyDays_isFresh() {
        val writtenAt = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS
        assertTrue(AlbumArtSnapshotPolicy.isFresh(writtenAt, writtenAt + AlbumArtSnapshotPolicy.MAX_AGE_MS))
    }

    @Test fun snapshotOlderThanThirtyDays_isStale() {
        val writtenAt = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS
        assertFalse(AlbumArtSnapshotPolicy.isFresh(writtenAt, writtenAt + 1L + AlbumArtSnapshotPolicy.MAX_AGE_MS))
    }

    @Test fun unsyncedOrFutureFileClock_doesNotExpireSnapshot() {
        assertTrue(AlbumArtSnapshotPolicy.isFresh(1_000L, ClockSanity.MIN_PLAUSIBLE_EPOCH_MS - 1L))
        assertTrue(
            AlbumArtSnapshotPolicy.isFresh(
                ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 10_000L,
                ClockSanity.MIN_PLAUSIBLE_EPOCH_MS
            )
        )
        assertFalse(AlbumArtSnapshotPolicy.isFresh(0L, ClockSanity.MIN_PLAUSIBLE_EPOCH_MS))
    }

    @Test fun profileOrPackageChange_rejectsSnapshot() {
        val requested = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")

        assertFalse(
            AlbumArtSnapshotPolicy.accepts(
                requested,
                AlbumArtSnapshotKey("OTHER", "com.spotify.music"),
                realArtworkVersionAtRequest = 4L,
                currentRealArtworkVersion = 4L
            )
        )
        assertFalse(
            AlbumArtSnapshotPolicy.accepts(
                requested,
                AlbumArtSnapshotKey("RUBEN", "com.youtube.music"),
                realArtworkVersionAtRequest = 4L,
                currentRealArtworkVersion = 4L
            )
        )
    }

    @Test fun realArtworkArrivingWhileDiskLoads_rejectsSnapshot() {
        assertFalse(
            AlbumArtSnapshotPolicy.accepts(
                requested = AlbumArtSnapshotKey("RUBEN", "com.spotify.music"),
                active = AlbumArtSnapshotKey("RUBEN", "com.spotify.music"),
                realArtworkVersionAtRequest = 4L,
                currentRealArtworkVersion = 5L
            )
        )
    }

    @Test fun coldStartWithoutVisibleArtwork_usesShortGrace() {
        PlaybackStatus.entries.forEach { status ->
            assertEquals(
                status.name,
                1_500L,
                AlbumArtSnapshotPolicy.missingArtworkDelay(false, status)
            )
        }
    }

    @Test fun playingOrBufferingWithVisibleArtwork_usesHandoffTimeout() {
        assertEquals(
            8_000L,
            AlbumArtSnapshotPolicy.missingArtworkDelay(true, PlaybackStatus.PLAYING)
        )
        assertEquals(
            8_000L,
            AlbumArtSnapshotPolicy.missingArtworkDelay(true, PlaybackStatus.BUFFERING)
        )
    }

    @Test fun pausedWithVisibleArtwork_doesNotReplaceIt() {
        assertNull(
            AlbumArtSnapshotPolicy.missingArtworkDelay(true, PlaybackStatus.PAUSED)
        )
    }

    @Test fun inactiveOrDisconnectedWithVisibleArtwork_usesShortGrace() {
        assertEquals(
            1_500L,
            AlbumArtSnapshotPolicy.missingArtworkDelay(true, PlaybackStatus.IDLE)
        )
        assertEquals(
            1_500L,
            AlbumArtSnapshotPolicy.missingArtworkDelay(true, PlaybackStatus.DISCONNECTED)
        )
    }
}

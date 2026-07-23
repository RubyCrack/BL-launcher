package com.ruben.launcherruby.features.music.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue(AlbumArtSnapshotPolicy.isFresh(1_000L, 1_000L + AlbumArtSnapshotPolicy.MAX_AGE_MS))
    }

    @Test fun snapshotOlderThanThirtyDays_isStale() {
        assertFalse(AlbumArtSnapshotPolicy.isFresh(1_000L, 1_001L + AlbumArtSnapshotPolicy.MAX_AGE_MS))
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
        assertEquals(1_500L, AlbumArtSnapshotPolicy.missingArtworkDelay(false, true))
    }

    @Test fun playingWithVisibleArtwork_usesHandoffTimeout() {
        assertEquals(8_000L, AlbumArtSnapshotPolicy.missingArtworkDelay(true, true))
    }

    @Test fun pausedWithVisibleArtwork_doesNotReplaceIt() {
        assertEquals(null, AlbumArtSnapshotPolicy.missingArtworkDelay(true, false))
    }
}

package com.ruben.launcherruby.features.music.artwork

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumArtSnapshotFilePolicyTest {

    @Test fun fileStem_isStableAndPathSafe() {
        val stem = AlbumArtSnapshotFilePolicy.fileStem(
            AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        )

        assertTrue(stem.matches(Regex("[a-z0-9_-]+")))
        assertEquals(
            stem,
            AlbumArtSnapshotFilePolicy.fileStem(
                AlbumArtSnapshotKey("ruben", "COM.SPOTIFY.MUSIC")
            )
        )
    }

    @Test fun fileStem_isDistinctForDifferentProfileOrPackage() {
        val spotify = AlbumArtSnapshotFilePolicy.fileStem(
            AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        )

        assertNotEquals(
            spotify,
            AlbumArtSnapshotFilePolicy.fileStem(
                AlbumArtSnapshotKey("OTHER", "com.spotify.music")
            )
        )
        assertNotEquals(
            spotify,
            AlbumArtSnapshotFilePolicy.fileStem(
                AlbumArtSnapshotKey("RUBEN", "com.youtube.music")
            )
        )
    }

    @Test fun temporaryFileName_isUniquePerOperationAndPathSafe() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val first = AlbumArtSnapshotFilePolicy.temporaryFileName(key, "operation-one")
        val second = AlbumArtSnapshotFilePolicy.temporaryFileName(key, "operation-two")

        assertTrue(first.matches(Regex("[a-z0-9_-]+\\.tmp")))
        assertNotEquals(first, second)
    }

    @Test fun expiryBoundary_keepsThirtyDaySnapshotAndRejectsOlderOne() {
        val writtenAt = 1_000L

        assertTrue(
            AlbumArtSnapshotPolicy.isFresh(
                writtenAt,
                writtenAt + AlbumArtSnapshotPolicy.MAX_AGE_MS
            )
        )
        assertFalse(
            AlbumArtSnapshotPolicy.isFresh(
                writtenAt,
                writtenAt + AlbumArtSnapshotPolicy.MAX_AGE_MS + 1L
            )
        )
    }
}

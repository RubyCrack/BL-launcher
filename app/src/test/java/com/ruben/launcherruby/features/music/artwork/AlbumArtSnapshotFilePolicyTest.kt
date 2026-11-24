package com.ruben.launcherruby.features.music.artwork

import com.ruben.launcherruby.core.time.ClockSanity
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
        val writtenAt = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS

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

    @Test fun cleanup_deletesExpiredSnapshotAndKeepsFreshSnapshot() {
        val nowMs = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + AlbumArtSnapshotPolicy.MAX_AGE_MS
        val snapshotName = "${AlbumArtSnapshotFilePolicy.fileStem(
            AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        )}.jpg"

        assertTrue(
            AlbumArtSnapshotFilePolicy.shouldDeleteDuringSweep(
                fileName = snapshotName,
                lastModifiedMs = nowMs - AlbumArtSnapshotPolicy.MAX_AGE_MS - 1L,
                nowMs = nowMs,
                activeTemporaryFileName = null
            )
        )
        assertFalse(
            AlbumArtSnapshotFilePolicy.shouldDeleteDuringSweep(
                fileName = snapshotName,
                lastModifiedMs = nowMs - AlbumArtSnapshotPolicy.MAX_AGE_MS,
                nowMs = nowMs,
                activeTemporaryFileName = null
            )
        )
    }

    @Test fun cleanup_keepsUnrelatedFiles() {
        assertFalse(
            AlbumArtSnapshotFilePolicy.shouldDeleteDuringSweep(
                fileName = "diagnostic.jpg",
                lastModifiedMs = 1L,
                nowMs = AlbumArtSnapshotPolicy.MAX_AGE_MS + 2L,
                activeTemporaryFileName = null
            )
        )
        assertFalse(
            AlbumArtSnapshotFilePolicy.shouldDeleteDuringSweep(
                fileName = "notes.txt",
                lastModifiedMs = 1L,
                nowMs = AlbumArtSnapshotPolicy.MAX_AGE_MS + 2L,
                activeTemporaryFileName = null
            )
        )
    }

    @Test fun cleanup_deletesOrphanTemporaryButKeepsActiveOperationTemporary() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val orphan = AlbumArtSnapshotFilePolicy.temporaryFileName(key, "old-operation")
        val active = AlbumArtSnapshotFilePolicy.temporaryFileName(key, "active-operation")

        assertTrue(
            AlbumArtSnapshotFilePolicy.shouldDeleteDuringSweep(
                fileName = orphan,
                lastModifiedMs = 1L,
                nowMs = 2L,
                activeTemporaryFileName = active
            )
        )
        assertFalse(
            AlbumArtSnapshotFilePolicy.shouldDeleteDuringSweep(
                fileName = active,
                lastModifiedMs = 1L,
                nowMs = 2L,
                activeTemporaryFileName = active
            )
        )
    }
}

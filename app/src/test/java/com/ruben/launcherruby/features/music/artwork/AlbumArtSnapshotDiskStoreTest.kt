package com.ruben.launcherruby.features.music.artwork

import com.ruben.launcherruby.core.time.ClockSanity
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AlbumArtSnapshotDiskStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test fun read_sweepsOrphanTemporaryAndExpiredSnapshots() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val orphan = File(directory, AlbumArtSnapshotFilePolicy.temporaryFileName(key, "interrupted"))
        val expired = snapshotFile(directory, key)
        val now = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + AlbumArtSnapshotPolicy.MAX_AGE_MS + 10_000L
        orphan.writeText("orphan")
        expired.writeText("expired")
        expired.setLastModified(now - AlbumArtSnapshotPolicy.MAX_AGE_MS - 1L)

        assertNull(AlbumArtSnapshotDiskStore(directory, textCodec, nowMs = { now }).read(key))

        assertFalse(orphan.exists())
        assertFalse(expired.exists())
    }

    @Test fun write_sweepsOrphanTemporaryAndExpiredSnapshotForAnotherKey() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val otherKey = AlbumArtSnapshotKey("PAPA", "com.youtube.music")
        val directory = temporaryFolder.newFolder()
        val orphan = File(
            directory,
            AlbumArtSnapshotFilePolicy.temporaryFileName(otherKey, "interrupted")
        )
        val expired = snapshotFile(directory, otherKey)
        val expiredRecovery = recoveryFile(directory, otherKey)
        val now = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + AlbumArtSnapshotPolicy.MAX_AGE_MS + 10_000L
        orphan.writeText("orphan")
        expired.writeText("expired")
        expiredRecovery.writeText("expired recovery")
        expired.setLastModified(now - AlbumArtSnapshotPolicy.MAX_AGE_MS - 1L)
        expiredRecovery.setLastModified(now - AlbumArtSnapshotPolicy.MAX_AGE_MS - 1L)

        assertTrue(AlbumArtSnapshotDiskStore(directory, textCodec, nowMs = { now }).write(key, "new"))

        assertFalse(orphan.exists())
        assertFalse(expired.exists())
        assertFalse(expiredRecovery.exists())
        assertEquals("new", snapshotFile(directory, key).readText())
    }

    @Test fun read_deletesCorruptRequestedSnapshot() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("corrupt")

        assertNull(AlbumArtSnapshotDiskStore(directory, textCodec).read(key))

        assertFalse(snapshot.exists())
    }

    @Test fun read_keepsFreshMatchingSnapshot() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val snapshot = snapshotFile(temporaryFolder.newFolder(), key)
        snapshot.writeText("fresh")

        assertEquals("fresh", AlbumArtSnapshotDiskStore(snapshot.parentFile!!, textCodec).read(key))

        assertTrue(snapshot.exists())
    }

    @Test fun read_keepsSnapshotWhenRtcClockIsUnsyncedOrBehindFileMtime() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("rtc-safe")
        snapshot.setLastModified(ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 86_400_000L)

        // Unsynced 2018 clock before NTP.
        val unsyncedStore = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            nowMs = { 1_528_000_000_000L }
        )
        assertEquals("rtc-safe", unsyncedStore.read(key))
        assertTrue(snapshot.exists())

        // Plausible clock slightly behind file mtime.
        val behindStore = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            nowMs = { ClockSanity.MIN_PLAUSIBLE_EPOCH_MS }
        )
        assertEquals("rtc-safe", behindStore.read(key))
        assertTrue(snapshot.exists())
    }

    @Test fun read_throttlesDirectorySweepAcrossFrequentReads() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("fresh")
        var elapsedNanos = 1_000_000_000L
        val store = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            elapsedNanos = { elapsedNanos }
        )

        assertEquals("fresh", store.read(key))

        val lateOrphan = File(directory, AlbumArtSnapshotFilePolicy.temporaryFileName(key, "late"))
        lateOrphan.writeText("late")
        elapsedNanos += 60_000_000_000L // 1 minute (< 10 min sweep interval)
        assertEquals("fresh", store.read(key))
        assertTrue(lateOrphan.exists())

        elapsedNanos += 10L * 60L * 1_000L * 1_000_000L
        assertEquals("fresh", store.read(key))
        assertFalse(lateOrphan.exists())
    }

    @Test(expected = OutOfMemoryError::class)
    fun read_doesNotSwallowOutOfMemoryError() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        snapshotFile(directory, key).writeText("fresh")
        val oomCodec = object : AlbumArtSnapshotCodec<String> {
            override fun encode(value: String, destination: File): Boolean = false
            override fun decode(source: File): String? = throw OutOfMemoryError("oom")
        }

        AlbumArtSnapshotDiskStore(directory, oomCodec).read(key)
    }

    @Test(expected = OutOfMemoryError::class)
    fun write_doesNotSwallowOutOfMemoryError() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val oomCodec = object : AlbumArtSnapshotCodec<String> {
            override fun encode(value: String, destination: File): Boolean = throw OutOfMemoryError("oom")
            override fun decode(source: File): String? = null
        }

        AlbumArtSnapshotDiskStore(directory, oomCodec).write(key, "new")
    }

    @Test fun failedEncoding_preservesPreviousSnapshot() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val failingCodec = object : AlbumArtSnapshotCodec<String> {
            override fun encode(value: String, destination: File): Boolean = false

            override fun decode(source: File): String? = null
        }

        assertFalse(AlbumArtSnapshotDiskStore(directory, failingCodec).write(key, "new"))

        assertEquals("previous", snapshot.readText())
        assertNoTemporaryFiles(directory)
    }

    @Test fun successfulEncoding_replacesPreviousSnapshotAndLeavesNoTemporary() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")

        assertTrue(AlbumArtSnapshotDiskStore(directory, textCodec).write(key, "new"))

        assertEquals("new", snapshot.readText())
        assertNoTemporaryFiles(directory)
    }

    @Test fun failedMove_preservesPreviousSnapshotAndDeletesTemporary() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val store = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            moveFile = { _, _ -> false }
        )

        assertFalse(store.write(key, "new"))

        assertEquals("previous", snapshot.readText())
        assertNoTemporaryFiles(directory)
    }

    @Test fun throwingMove_returnsFalseAndDeletesTemporary() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val store = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            moveFile = { _, _ -> throw IOException("move failed") }
        )

        assertFalse(store.write(key, "new"))

        assertEquals("previous", snapshot.readText())
        assertNoTemporaryFiles(directory)
    }

    private fun snapshotFile(directory: File, key: AlbumArtSnapshotKey): File =
        File(directory, "${AlbumArtSnapshotFilePolicy.fileStem(key)}.jpg")

    private fun recoveryFile(directory: File, key: AlbumArtSnapshotKey): File =
        File(directory, AlbumArtSnapshotFilePolicy.recoveryFileName(key))

    private fun assertNoTemporaryFiles(directory: File) {
        assertTrue(directory.listFiles().orEmpty().none { file -> file.name.endsWith(".tmp") })
    }

    private companion object {
        val textCodec = object : AlbumArtSnapshotCodec<String> {
            override fun encode(value: String, destination: File): Boolean = runCatching {
                destination.writeBytes(value.toByteArray(StandardCharsets.UTF_8))
                true
            }.getOrDefault(false)

            override fun decode(source: File): String? =
                source.readBytes().toString(StandardCharsets.UTF_8).takeUnless { it == "corrupt" }
        }
    }
}

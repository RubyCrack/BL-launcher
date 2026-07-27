package com.ruben.launcherruby.features.music.artwork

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
        orphan.writeText("orphan")
        expired.writeText("expired")
        expired.setLastModified(System.currentTimeMillis() - AlbumArtSnapshotPolicy.MAX_AGE_MS - 1L)

        assertNull(AlbumArtSnapshotDiskStore(directory, textCodec).read(key))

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
        orphan.writeText("orphan")
        expired.writeText("expired")
        expiredRecovery.writeText("expired recovery")
        expired.setLastModified(System.currentTimeMillis() - AlbumArtSnapshotPolicy.MAX_AGE_MS - 1L)
        expiredRecovery.setLastModified(
            System.currentTimeMillis() - AlbumArtSnapshotPolicy.MAX_AGE_MS - 1L
        )

        assertTrue(AlbumArtSnapshotDiskStore(directory, textCodec).write(key, "new"))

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
        assertFalse(recoveryFile(directory, key).exists())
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

    @Test fun destructiveFailedMove_restoresPreviousSnapshotAndDeletesTemporary() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val store = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            moveFile = { _, destination ->
                destination.delete()
                false
            }
        )

        assertFalse(store.write(key, "new"))

        assertEquals("previous", snapshot.readText())
        assertNoTemporaryFiles(directory)
    }

    @Test fun destructiveThrowingMove_restoresPreviousSnapshotAndDeletesTemporary() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val store = AlbumArtSnapshotDiskStore(
            directory,
            textCodec,
            moveFile = { _, destination ->
                destination.writeText("damaged")
                throw IOException("replacement failed")
            }
        )

        assertFalse(store.write(key, "new"))

        assertEquals("previous", snapshot.readText())
        assertNoTemporaryFiles(directory)
    }

    @Test fun failedRollback_keepsRecoverableSnapshotForNextRead() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val store = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            restoreFile = { _, _ -> false },
            moveFile = { _, destination ->
                destination.writeText("damaged")
                false
            }
        )

        assertFalse(store.write(key, "new"))
        assertTrue(recoveryFile(directory, key).isFile)

        assertEquals("previous", AlbumArtSnapshotDiskStore(directory, textCodec).read(key))
        assertFalse(recoveryFile(directory, key).exists())
        assertEquals("previous", snapshot.readText())
    }

    @Test fun destructiveFailedMove_preservesPreviousSnapshotAge() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        val previousModifiedMs = System.currentTimeMillis() - 86_400_000L
        snapshot.writeText("previous")
        assertTrue(snapshot.setLastModified(previousModifiedMs))
        val store = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            moveFile = { _, destination ->
                destination.delete()
                false
            }
        )

        assertFalse(store.write(key, "new"))

        assertEquals(previousModifiedMs, snapshot.lastModified())
    }

    @Test fun failedBackupPreparation_preservesPreviousSnapshotAndSkipsReplacement() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val store = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            moveFile = { _, destination ->
                destination.delete()
                true
            },
            copyFile = { _, _ -> false }
        )

        assertFalse(store.write(key, "new"))

        assertEquals("previous", snapshot.readText())
        assertNoTemporaryFiles(directory)
    }

    @Test fun partialBackupCopy_neverPublishesRecovery() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val store = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            copyFile = { _, staging ->
                staging.writeText("partial")
                false
            }
        )

        assertFalse(store.write(key, "new"))

        assertEquals("previous", snapshot.readText())
        assertFalse(recoveryFile(directory, key).exists())
        assertNoTemporaryFiles(directory)
    }

    @Test fun failedRecoveryPublication_preservesPreviousSnapshot() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val store = AlbumArtSnapshotDiskStore(
            directory = directory,
            codec = textCodec,
            publishRecoveryFile = { _, _ -> false }
        )

        assertFalse(store.write(key, "new"))

        assertEquals("previous", snapshot.readText())
        assertFalse(recoveryFile(directory, key).exists())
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

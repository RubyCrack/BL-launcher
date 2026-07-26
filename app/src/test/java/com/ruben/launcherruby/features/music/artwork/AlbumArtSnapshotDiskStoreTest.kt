package com.ruben.launcherruby.features.music.artwork

import java.io.File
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
        assertNoTemporaryFiles(directory)
    }

    @Test fun failedMove_preservesPreviousSnapshotAndDeletesTemporary() {
        val key = AlbumArtSnapshotKey("RUBEN", "com.spotify.music")
        val directory = temporaryFolder.newFolder()
        val snapshot = snapshotFile(directory, key)
        snapshot.writeText("previous")
        val store = AlbumArtSnapshotDiskStore(directory, textCodec) { _, _ -> false }

        assertFalse(store.write(key, "new"))

        assertEquals("previous", snapshot.readText())
        assertNoTemporaryFiles(directory)
    }

    private fun snapshotFile(directory: File, key: AlbumArtSnapshotKey): File =
        File(directory, "${AlbumArtSnapshotFilePolicy.fileStem(key)}.jpg")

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

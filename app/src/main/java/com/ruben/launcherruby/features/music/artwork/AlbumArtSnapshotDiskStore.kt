package com.ruben.launcherruby.features.music.artwork

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal interface AlbumArtSnapshotCodec<T> {
    fun encode(value: T, destination: File): Boolean
    fun decode(source: File): T?
}

internal class AlbumArtSnapshotDiskStore<T>(
    private val directory: File,
    private val codec: AlbumArtSnapshotCodec<T>,
    private val copyFile: (File, File) -> Boolean = { source, destination ->
        copyFileWithReplacement(source, destination)
    },
    private val moveFile: (File, File) -> Boolean = { source, destination ->
        moveFileWithReplacement(source, destination)
    }
) {

    fun read(key: AlbumArtSnapshotKey): T? = runCatching {
        if (!key.isValid || !ensureDirectory()) return@runCatching null

        sweepExpiredAndTemporaryFiles(activeTemporaryFileName = null)
        val snapshot = snapshotFile(key)
        if (!snapshot.isFile) {
            if (snapshot.exists()) snapshot.delete()
            return@runCatching null
        }
        if (!AlbumArtSnapshotPolicy.isFresh(snapshot.lastModified(), System.currentTimeMillis())) {
            snapshot.delete()
            return@runCatching null
        }

        codec.decode(snapshot) ?: run {
            snapshot.delete()
            null
        }
    }.getOrNull()

    fun write(key: AlbumArtSnapshotKey, value: T): Boolean = runCatching {
        if (!key.isValid || !ensureDirectory()) return@runCatching false

        val operationId = UUID.randomUUID().toString()
        val temporary = File(
            directory,
            AlbumArtSnapshotFilePolicy.temporaryFileName(key, "$operationId-write")
        )
        val backup = File(
            directory,
            AlbumArtSnapshotFilePolicy.temporaryFileName(key, "$operationId-backup")
        )
        sweepExpiredAndTemporaryFiles(activeTemporaryFileName = temporary.name)

        try {
            if (!codec.encode(value, temporary)) return@runCatching false

            val destination = snapshotFile(key)
            val hadDestination = destination.exists()
            if (hadDestination && !prepareBackup(destination, backup)) {
                return@runCatching false
            }

            val moved = runCatching { moveFile(temporary, destination) }.getOrDefault(false)
            if (!moved) {
                if (hadDestination) {
                    copyFileWithReplacement(backup, destination)
                } else {
                    destination.delete()
                }
            }
            moved
        } finally {
            temporary.delete()
            backup.delete()
        }
    }.getOrDefault(false)

    private fun ensureDirectory(): Boolean =
        if (directory.exists()) directory.isDirectory else directory.mkdirs()

    private fun snapshotFile(key: AlbumArtSnapshotKey): File =
        File(directory, "${AlbumArtSnapshotFilePolicy.fileStem(key)}.jpg")

    private fun prepareBackup(destination: File, backup: File): Boolean =
        destination.isFile &&
            runCatching { copyFile(destination, backup) }.getOrDefault(false) &&
            backup.isFile

    private fun sweepExpiredAndTemporaryFiles(activeTemporaryFileName: String?) {
        val nowMs = System.currentTimeMillis()
        directory.listFiles()?.forEach { file ->
            if (
                file.isFile &&
                AlbumArtSnapshotFilePolicy.shouldDeleteDuringSweep(
                    fileName = file.name,
                    lastModifiedMs = file.lastModified(),
                    nowMs = nowMs,
                    activeTemporaryFileName = activeTemporaryFileName
                )
            ) {
                file.delete()
            }
        }
    }

    private companion object {
        fun copyFileWithReplacement(source: File, destination: File): Boolean = try {
            Files.copy(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            false
        }

        fun moveFileWithReplacement(source: File, destination: File): Boolean = try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
            true
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            false
        }
    }
}

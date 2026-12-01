package com.ruben.launcherruby.features.music.artwork

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.logging.Logger

internal interface AlbumArtSnapshotCodec<T> {
    fun encode(value: T, destination: File): Boolean
    fun decode(source: File): T?
}

internal class AlbumArtSnapshotDiskStore<T>(
    private val directory: File,
    private val codec: AlbumArtSnapshotCodec<T>,
    private val moveFile: (File, File) -> Boolean = ::moveFileWithReplacement,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val elapsedNanos: () -> Long = System::nanoTime
) {
    private var lastSweepNanos = Long.MIN_VALUE

    fun read(key: AlbumArtSnapshotKey): T? = try {
        if (!key.isValid || !ensureDirectory()) {
            null
        } else {
            maybeSweepExpiredAndTemporaryFiles(activeTemporaryFileName = null)
            val snapshot = snapshotFile(key)
            when {
                !snapshot.isFile -> {
                    deleteCacheFile(snapshot)
                    null
                }
                !AlbumArtSnapshotPolicy.isFresh(snapshot.lastModified(), nowMs()) -> {
                    deleteCacheFile(snapshot)
                    null
                }
                else -> codec.decode(snapshot) ?: run {
                    deleteCacheFile(snapshot)
                    null
                }
            }
        }
    } catch (_: Exception) {
        null
    }

    fun write(key: AlbumArtSnapshotKey, value: T): Boolean = try {
        if (!key.isValid || !ensureDirectory()) {
            false
        } else {
            val temporary = File(
                directory,
                AlbumArtSnapshotFilePolicy.temporaryFileName(key, UUID.randomUUID().toString())
            )
            maybeSweepExpiredAndTemporaryFiles(activeTemporaryFileName = temporary.name)
            try {
                codec.encode(value, temporary) && moveFile(temporary, snapshotFile(key))
            } finally {
                deleteCacheFile(temporary)
            }
        }
    } catch (_: Exception) {
        false
    }

    private fun ensureDirectory(): Boolean =
        if (directory.exists()) directory.isDirectory else directory.mkdirs()

    private fun snapshotFile(key: AlbumArtSnapshotKey): File =
        File(directory, "${AlbumArtSnapshotFilePolicy.fileStem(key)}.jpg")

    private fun maybeSweepExpiredAndTemporaryFiles(activeTemporaryFileName: String?) {
        val currentNanos = elapsedNanos()
        if (lastSweepNanos != Long.MIN_VALUE && currentNanos - lastSweepNanos < SWEEP_INTERVAL_NANOS) {
            return
        }
        lastSweepNanos = currentNanos
        val currentWallMs = nowMs()
        directory.listFiles()?.forEach { file ->
            if (
                file.isFile &&
                AlbumArtSnapshotFilePolicy.shouldDeleteDuringSweep(
                    fileName = file.name,
                    lastModifiedMs = file.lastModified(),
                    nowMs = currentWallMs,
                    activeTemporaryFileName = activeTemporaryFileName
                )
            ) {
                deleteCacheFile(file)
            }
        }
    }

    private fun deleteCacheFile(file: File) {
        if (!file.delete() && file.exists()) {
            logger.warning("Could not remove album art cache file: ${file.name}")
        }
    }

    private companion object {
        val logger: Logger = Logger.getLogger(AlbumArtSnapshotDiskStore::class.java.name)

        const val SWEEP_INTERVAL_NANOS = 10L * 60L * 1_000L * 1_000_000L

        fun moveFileWithReplacement(source: File, destination: File): Boolean = try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
            true
        } catch (_: AtomicMoveNotSupportedException) {
            try {
                Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
                true
            } catch (_: Exception) {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}

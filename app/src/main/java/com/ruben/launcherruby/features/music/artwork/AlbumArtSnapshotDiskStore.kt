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
    private val restoreFile: (File, File) -> Boolean = { source, destination ->
        copyFileWithReplacement(source, destination)
    },
    private val publishRecoveryFile: (File, File) -> Boolean = { source, destination ->
        moveFileAtomically(source, destination)
    },
    private val moveFile: (File, File) -> Boolean = { source, destination ->
        moveFileWithReplacement(source, destination)
    }
) {

    fun read(key: AlbumArtSnapshotKey): T? = runCatching {
        if (!key.isValid || !ensureDirectory()) return@runCatching null

        val snapshot = snapshotFile(key)
        if (!restorePendingSnapshot(snapshot, recoveryFile(key))) return@runCatching null
        sweepExpiredAndTemporaryFiles(activeTemporaryFileName = null)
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
        val recoveryStaging = File(
            directory,
            AlbumArtSnapshotFilePolicy.temporaryFileName(key, "$operationId-recovery")
        )
        val recovery = recoveryFile(key)
        sweepExpiredAndTemporaryFiles(activeTemporaryFileName = temporary.name)

        try {
            val destination = snapshotFile(key)
            if (!restorePendingSnapshot(destination, recovery)) return@runCatching false
            if (!codec.encode(value, temporary)) return@runCatching false

            val hadDestination = destination.exists()
            if (hadDestination && !prepareBackup(destination, recoveryStaging, recovery)) {
                recovery.delete()
                return@runCatching false
            }

            val moved = runCatching { moveFile(temporary, destination) }.getOrDefault(false)
            when {
                moved && !hadDestination -> true
                moved -> recovery.delete()
                hadDestination -> {
                    restorePendingSnapshot(destination, recovery)
                    false
                }
                else -> {
                    destination.delete()
                    false
                }
            }
        } finally {
            temporary.delete()
            recoveryStaging.delete()
        }
    }.getOrDefault(false)

    private fun ensureDirectory(): Boolean =
        if (directory.exists()) directory.isDirectory else directory.mkdirs()

    private fun snapshotFile(key: AlbumArtSnapshotKey): File =
        File(directory, "${AlbumArtSnapshotFilePolicy.fileStem(key)}.jpg")

    private fun recoveryFile(key: AlbumArtSnapshotKey): File =
        File(directory, AlbumArtSnapshotFilePolicy.recoveryFileName(key))

    private fun prepareBackup(destination: File, staging: File, recovery: File): Boolean {
        if (!destination.isFile) return false
        val previousModifiedMs = destination.lastModified()
        val copied =
            runCatching { copyFile(destination, staging) }.getOrDefault(false) &&
                staging.isFile &&
                staging.setLastModified(previousModifiedMs)
        if (!copied) return false

        val published =
            runCatching { publishRecoveryFile(staging, recovery) }.getOrDefault(false) &&
                recovery.isFile &&
                recovery.setLastModified(previousModifiedMs)
        if (!published) recovery.delete()
        return published
    }

    private fun restorePendingSnapshot(destination: File, recovery: File): Boolean {
        if (!recovery.exists()) return true
        if (!recovery.isFile) return false

        val previousModifiedMs = recovery.lastModified()
        val restored =
            runCatching { restoreFile(recovery, destination) }.getOrDefault(false) &&
                destination.isFile &&
                destination.setLastModified(previousModifiedMs)
        return restored && (recovery.delete() || !recovery.exists())
    }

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
            Files.copy(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.COPY_ATTRIBUTES
            )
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

        fun moveFileAtomically(source: File, destination: File): Boolean = try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
            true
        } catch (_: Exception) {
            false
        }
    }
}

package com.ruben.launcherruby.features.music.artwork

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object AlbumArtSnapshotFilePolicy {
    fun fileStem(key: AlbumArtSnapshotKey): String =
        "album_art_${sha256(key.normalizedProfile)}_${sha256(key.normalizedPackage)}"

    fun temporaryFileName(key: AlbumArtSnapshotKey, operationId: String): String =
        "${fileStem(key)}_${sha256(operationId)}.tmp"

    fun shouldDeleteDuringSweep(
        fileName: String,
        lastModifiedMs: Long,
        nowMs: Long,
        activeTemporaryFileName: String?
    ): Boolean = when {
        fileName == activeTemporaryFileName -> false
        fileName.startsWith(FILE_PREFIX) && fileName.endsWith(TEMPORARY_SUFFIX) -> true
        fileName.startsWith(FILE_PREFIX) && fileName.endsWith(SNAPSHOT_SUFFIX) ->
            !AlbumArtSnapshotPolicy.isFresh(lastModifiedMs, nowMs)
        else -> false
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }

    private const val FILE_PREFIX = "album_art_"
    private const val SNAPSHOT_SUFFIX = ".jpg"
    private const val TEMPORARY_SUFFIX = ".tmp"
}

class AlbumArtSnapshotStore(context: Context) {

    private val directory = File(context.applicationContext.filesDir, DIRECTORY_NAME)

    suspend fun read(key: AlbumArtSnapshotKey): Bitmap? = withContext(DispatcherProvider.io) {
        snapshotMutex.withLock { readBlocking(key) }
    }

    suspend fun write(key: AlbumArtSnapshotKey, bitmap: Bitmap): Boolean =
        withContext(DispatcherProvider.io) { snapshotMutex.withLock { writeBlocking(key, bitmap) } }

    private fun readBlocking(key: AlbumArtSnapshotKey): Bitmap? = runCatching {
        if (!key.isValid) return@runCatching null

        val snapshot = snapshotFile(key)
        if (!snapshot.isFile) {
            if (snapshot.exists()) snapshot.delete()
            return@runCatching null
        }
        if (!AlbumArtSnapshotPolicy.isFresh(snapshot.lastModified(), System.currentTimeMillis())) {
            snapshot.delete()
            return@runCatching null
        }

        decodeSnapshot(snapshot) ?: run {
            snapshot.delete()
            null
        }
    }.getOrNull()

    private fun writeBlocking(key: AlbumArtSnapshotKey, bitmap: Bitmap): Boolean = runCatching {
        if (!key.isValid || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return@runCatching false
        }
        if (!directory.exists() && !directory.mkdirs()) return@runCatching false
        if (!directory.isDirectory) return@runCatching false

        val snapshot = snapshotFile(key)
        val temporary = File(
            directory,
            AlbumArtSnapshotFilePolicy.temporaryFileName(key, UUID.randomUUID().toString())
        )
        sweepExpiredAndTemporaryFiles(temporary.name)
        val prepared = scaleForSnapshot(bitmap)

        try {
            val compressed = FileOutputStream(temporary).use { output ->
                prepared.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            }
            compressed && temporary.renameTo(snapshot)
        } finally {
            if (!prepared.isRecycled) prepared.recycle()
            temporary.delete()
        }
    }.getOrDefault(false)

    private fun snapshotFile(key: AlbumArtSnapshotKey): File =
        File(directory, "${AlbumArtSnapshotFilePolicy.fileStem(key)}.jpg")

    private fun sweepExpiredAndTemporaryFiles(activeTemporaryFileName: String) {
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

    private fun decodeSnapshot(snapshot: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(snapshot.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        val decoded = BitmapFactory.decodeFile(snapshot.path, options) ?: return null
        return try {
            scaleForSnapshot(decoded)
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    private fun scaleForSnapshot(bitmap: Bitmap): Bitmap {
        val largestSide = maxOf(bitmap.width, bitmap.height)
        val scale = minOf(1f, MAX_SNAPSHOT_SIDE_PX.toFloat() / largestSide)
        val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        Canvas(scaled).drawBitmap(bitmap, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), SCALE_PAINT)
        return scaled
    }

    private fun sampleSizeFor(width: Int, height: Int): Int {
        var sampleSize = 1
        while (maxOf(width, height) / (sampleSize * 2) >= MAX_SNAPSHOT_SIDE_PX) {
            sampleSize *= 2
        }
        return sampleSize
    }

    private companion object {
        const val DIRECTORY_NAME = "album_art_snapshots"
        const val MAX_SNAPSHOT_SIDE_PX = 512
        const val JPEG_QUALITY = 82
        val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)
        val snapshotMutex = Mutex()
    }
}

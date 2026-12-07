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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object AlbumArtSnapshotFilePolicy {
    fun fileStem(key: AlbumArtSnapshotKey): String =
        "album_art_${sha256(key.normalizedProfile)}_${sha256(key.normalizedPackage)}"

    fun temporaryFileName(key: AlbumArtSnapshotKey, operationId: String): String =
        "${fileStem(key)}_${sha256(operationId)}.tmp"

    fun recoveryFileName(key: AlbumArtSnapshotKey): String =
        "${fileStem(key)}.recovery"

    fun shouldDeleteDuringSweep(
        fileName: String,
        lastModifiedMs: Long,
        nowMs: Long,
        activeTemporaryFileName: String?
    ): Boolean = when {
        fileName == activeTemporaryFileName -> false
        fileName.startsWith(FILE_PREFIX) && fileName.endsWith(TEMPORARY_SUFFIX) -> true
        fileName.startsWith(FILE_PREFIX) && fileName.endsWith(RECOVERY_SUFFIX) ->
            !AlbumArtSnapshotPolicy.isFresh(lastModifiedMs, nowMs)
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
    private const val RECOVERY_SUFFIX = ".recovery"
}

class AlbumArtSnapshotStore(context: Context) {

    private val directory = File(context.applicationContext.filesDir, DIRECTORY_NAME)
    private val bitmapCodec = object : AlbumArtSnapshotCodec<Bitmap> {
        override fun encode(value: Bitmap, destination: File): Boolean = compressSnapshot(value, destination)

        override fun decode(source: File): Bitmap? = decodeSnapshot(source)
    }
    private val diskStore = AlbumArtSnapshotDiskStore(directory, bitmapCodec)

    suspend fun read(key: AlbumArtSnapshotKey): Bitmap? {
        var decoded: Bitmap? = null
        try {
            withContext(DispatcherProvider.artwork) {
                snapshotMutex.withLock { decoded = readBlocking(key) }
            }
            currentCoroutineContext().ensureActive()
            return decoded.also { decoded = null }
        } finally {
            decoded?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    suspend fun write(key: AlbumArtSnapshotKey, bitmap: Bitmap): Boolean =
        withContext(DispatcherProvider.artwork) { snapshotMutex.withLock { writeBlocking(key, bitmap) } }

    private fun readBlocking(key: AlbumArtSnapshotKey): Bitmap? = diskStore.read(key)

    private fun writeBlocking(key: AlbumArtSnapshotKey, bitmap: Bitmap): Boolean = runCatching {
        if (!key.isValid || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return@runCatching false
        }
        diskStore.write(key, bitmap)
    }.getOrDefault(false)

    private fun compressSnapshot(bitmap: Bitmap, destination: File): Boolean {
        val targetSize = AlbumArtSnapshotSizingPolicy.resolve(bitmap.width, bitmap.height) ?: return false
        val prepared = if (
            bitmap.config == Bitmap.Config.RGB_565 &&
            !AlbumArtSnapshotSizingPolicy.requiresCopy(bitmap.width, bitmap.height, targetSize)
        ) bitmap else scaleForSnapshot(bitmap, targetSize)
        return try {
            FileOutputStream(destination).use { output ->
                prepared.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)
            }
        } finally {
            if (prepared !== bitmap && !prepared.isRecycled) prepared.recycle()
        }
    }

    private fun decodeSnapshot(snapshot: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(snapshot.path, bounds)
        val targetSize = AlbumArtSnapshotSizingPolicy.resolve(bounds.outWidth, bounds.outHeight)
            ?: return null

        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inSampleSize = AlbumArtSnapshotSizingPolicy.sampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        val decoded = BitmapFactory.decodeFile(snapshot.path, options) ?: return null
        if (
            decoded.config == Bitmap.Config.RGB_565 &&
            !AlbumArtSnapshotSizingPolicy.requiresCopy(decoded.width, decoded.height, targetSize)
        ) {
            return decoded
        }
        return try {
            scaleForSnapshot(decoded, targetSize)
        } finally {
            if (!decoded.isRecycled) decoded.recycle()
        }
    }

    private fun scaleForSnapshot(bitmap: Bitmap, targetSize: AlbumArtSnapshotSize): Bitmap {
        val scaled = Bitmap.createBitmap(targetSize.width, targetSize.height, Bitmap.Config.RGB_565)
        try {
            Canvas(scaled).drawBitmap(
                bitmap,
                null,
                RectF(0f, 0f, targetSize.width.toFloat(), targetSize.height.toFloat()),
                SCALE_PAINT
            )
            return scaled
        } catch (failure: Throwable) {
            scaled.recycle()
            throw failure
        }
    }

    private companion object {
        const val DIRECTORY_NAME = "album_art_snapshots"
        const val JPEG_QUALITY = 82
        val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)
        val snapshotMutex = Mutex()
    }
}

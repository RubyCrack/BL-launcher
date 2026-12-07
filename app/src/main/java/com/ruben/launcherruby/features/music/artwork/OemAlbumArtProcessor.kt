package com.ruben.launcherruby.features.music.artwork

import android.graphics.Bitmap
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient.MediaMetadataSnapshot
import kotlinx.coroutines.*
import java.nio.ByteBuffer

/** Main-owned cache; raw OEM ARGB pixels are decoded only on a worker. */
internal class OemAlbumArtProcessor(
    private val onReady: () -> Unit,
    private val workerDispatcher: CoroutineDispatcher = DispatcherProvider.artwork,
    private val deliveryDispatcher: CoroutineDispatcher = DispatcherProvider.main,
    private val decodeArtwork: (Int, Int, ByteArray) -> Bitmap? = ::decode
) {
    private var pixels: ByteArray? = null
    private var width = 0
    private var height = 0
    private var bitmap: Bitmap? = null
    private var job: Job? = null
    private var token: Any? = null

    fun artwork(metadata: MediaMetadataSnapshot, scope: CoroutineScope): Bitmap? {
        if (pixels === metadata.artPixels && width == metadata.artWidth && height == metadata.artHeight) return bitmap
        reset()
        pixels = metadata.artPixels
        width = metadata.artWidth
        height = metadata.artHeight
        val bytes = pixels ?: return null
        val w = width
        val h = height
        if (!validPixels(w, h, bytes.size)) return null
        val request = Any().also { token = it }
        job = scope.launch(workerDispatcher) {
            var decoded: Bitmap? = null
            try {
                ensureActive()
                decoded = decodeArtwork(w, h, bytes)
                ensureActive()
                withContext(deliveryDispatcher) {
                    if (token === request) {
                        bitmap = decoded
                        decoded = null
                        onReady()
                    }
                }
            } finally {
                decoded?.recycle()
            }
        }
        return null
    }

    fun reset() {
        token = null
        job?.cancel()
        job = null
        pixels = null
        bitmap = null
        width = 0
        height = 0
    }

    companion object {
        internal fun validPixels(width: Int, height: Int, size: Int): Boolean =
            width in 1..1024 && height in 1..1024 && width.toLong() * height * 4L == size.toLong()

        internal fun decode(width: Int, height: Int, pixels: ByteArray): Bitmap? {
            if (!validPixels(width, height, pixels.size)) return null
            return try {
                val raw = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    raw.copyPixelsFromBuffer(ByteBuffer.wrap(pixels))
                    AlbumArtProcessor.convert(raw)
                } finally { raw.recycle() }
            } catch (_: IllegalArgumentException) { null
            } catch (_: OutOfMemoryError) { null }
        }
    }
}

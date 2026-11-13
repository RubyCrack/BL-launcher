package com.ruben.launcherruby.features.music.artwork

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.*

/** Main owns requests/cache; pixel conversions share one CPU worker. Consumers own published images. */
class AlbumArtProcessor(
    private val onReady: () -> Unit = {},
    private val workerDispatcher: CoroutineDispatcher = DispatcherProvider.artwork,
    private val deliveryDispatcher: CoroutineDispatcher = DispatcherProvider.main,
    private val processBitmap: (Bitmap) -> Bitmap? = ::convert
) {
    private var ultimaCaratulaRaw: Bitmap? = null
    private var ultimaCaratulaProcesada: Bitmap? = null
    private var ultimaCaratulaGeneration = -1
    private var ultimaCaratulaWidth = -1
    private var ultimaCaratulaHeight = -1
    private var job: Job? = null
    private var token: Any? = null
    private var ultimaCaratulaUris: List<String> = emptyList()
    private var conversionFailed = false

    /** URI loaders transfer an owned, bounded image; published output belongs to consumers. */
    fun artwork(
        src: Bitmap?, scope: CoroutineScope,
        uris: List<String> = emptyList(),
        loadUri: suspend (List<String>) -> Bitmap? = { null }
    ): Bitmap? {
        val raw = src?.takeUnless { it.isRecycled }
        if (raw == null && uris.isEmpty()) { reset(); return null }
        if (raw != null && matches(raw) && (conversionFailed || ultimaCaratulaProcesada != null || job?.isActive == true))
            return ultimaCaratulaProcesada
        // A failed URI is retried on metadata/context change, never on every playback tick.
        if (raw == null && ultimaCaratulaRaw == null && ultimaCaratulaUris == uris && token != null)
            return ultimaCaratulaProcesada
        reset()
        if (raw != null) remember(raw)
        ultimaCaratulaUris = uris.toList()
        val requestedUris = ultimaCaratulaUris
        val generation = ultimaCaratulaGeneration
        val width = ultimaCaratulaWidth
        val height = ultimaCaratulaHeight
        val request = Any().also { token = it }
        // Install ownership before starting, including dispatchers that can execute immediately.
        job = scope.launch(workerDispatcher, start = CoroutineStart.LAZY) {
            var output: Bitmap? = null
            try {
                ensureActive()
                output = try {
                    if (raw != null) processBitmap(raw) else loadUri(requestedUris)
                } catch (cancelled: CancellationException) { throw cancelled
                } catch (_: RuntimeException) { null
                } catch (_: OutOfMemoryError) { null }
                ensureActive()
                if (raw != null || output != null) withContext(deliveryDispatcher) {
                    if (token === request && (raw == null || (!raw.isRecycled && raw.generationId == generation &&
                        raw.width == width && raw.height == height))
                    ) {
                        ultimaCaratulaProcesada = output
                        conversionFailed = raw != null && output == null
                        output = null
                        job = null
                        if (ultimaCaratulaProcesada != null) onReady()
                    }
                }
            } finally {
                output?.recycle()
            }
        }
        job?.start()
        return null
    }

    /** Blocking conversion for worker-only callers, currently the OEM decoder. */
    fun scale(src: Bitmap?): Bitmap? {
        if (src == null || src.isRecycled) { reset(); return null }
        if (matches(src)) return ultimaCaratulaProcesada
        reset()
        remember(src)
        return convert(src).also { ultimaCaratulaProcesada = it }
    }

    fun reset() {
        token = null
        job?.cancel()
        job = null
        ultimaCaratulaRaw = null
        ultimaCaratulaProcesada = null
        ultimaCaratulaGeneration = -1
        ultimaCaratulaWidth = -1
        ultimaCaratulaHeight = -1
        ultimaCaratulaUris = emptyList()
        conversionFailed = false
    }

    private fun matches(src: Bitmap): Boolean = src === ultimaCaratulaRaw &&
        src.generationId == ultimaCaratulaGeneration && src.width == ultimaCaratulaWidth &&
        src.height == ultimaCaratulaHeight

    private fun remember(src: Bitmap) {
        ultimaCaratulaRaw = src
        ultimaCaratulaGeneration = src.generationId
        ultimaCaratulaWidth = src.width
        ultimaCaratulaHeight = src.height
    }

    private companion object {
        // Covers the ~538px artwork widget without upscaling on supported head units.
        const val MAX_CARATULA_PX = 640
        val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

        fun convert(src: Bitmap): Bitmap? {
            if (src.width <= MAX_CARATULA_PX && src.height <= MAX_CARATULA_PX)
                return src.copy(Bitmap.Config.RGB_565, false)
            val ratio = MAX_CARATULA_PX.toFloat() / maxOf(src.width, src.height)
            val width = (src.width * ratio).toInt().coerceAtLeast(1)
            val height = (src.height * ratio).toInt().coerceAtLeast(1)
            val output = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
            try {
                Canvas(output).drawBitmap(src, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), SCALE_PAINT)
                return output
            } catch (failure: Throwable) {
                output.recycle()
                throw failure
            }
        }
    }
}

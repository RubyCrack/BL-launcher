package com.ruben.launcherruby.features.music.artwork

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadata
import android.os.SystemClock
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.lang.ref.WeakReference
import kotlinx.coroutines.*

/** Main owns requests/cache; pixel conversions share one CPU worker. Consumers own published images. */
class AlbumArtProcessor(
    private val onReady: () -> Unit = {},
    private val workerDispatcher: CoroutineDispatcher = DispatcherProvider.artwork,
    private val deliveryDispatcher: CoroutineDispatcher = DispatcherProvider.main,
    private val processBitmap: (Bitmap) -> Bitmap? = ::convert
) {
    internal var elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime
    private var ultimaCaratulaRaw: WeakReference<Bitmap>? = null
    private var ultimaCaratulaProcesada: Bitmap? = null
    private var ultimaCaratulaMetadata: MediaMetadata? = null
    private var ultimaCaratulaGeneration = -1
    private var ultimaCaratulaWidth = -1
    private var ultimaCaratulaHeight = -1
    private var job: Job? = null
    private var token: Any? = null
    private var ultimaCaratulaUris: List<String> = emptyList()
    private var sessionMetadata: WeakReference<MediaMetadata>? = null
    private var sessionTrack: ArtworkTrack? = null
    private var sessionAllowsUri = false
    private var retryUriAfterMs = 0L

    private data class ArtworkTrack(val mediaId: String, val title: String?, val artist: String?, val album: String?)

    val hasSettledArtwork: Boolean
        get() = job == null && (token != null || ultimaCaratulaProcesada != null)
    val currentArtwork: Bitmap?
        get() = ultimaCaratulaProcesada
    private val hasReusableRequest: Boolean
        get() = token != null && (job == null || job?.isActive == true)

    // Binder can return a new Bitmap on every read; retain metadata only while artwork is in flight.
    internal fun sessionArtwork(
        metadata: MediaMetadata?,
        scope: CoroutineScope,
        allowUriFallback: Boolean = true,
        loadUri: suspend (List<String>) -> Bitmap?
    ): Bitmap? {
        val cachedMetadata = sessionMetadata?.get()
        if (metadata != null && metadata === cachedMetadata && sessionAllowsUri == allowUriFallback &&
            hasReusableRequest
        ) {
            return ultimaCaratulaProcesada
        }
        if (metadata == null) {
            if (sessionTrack != null || token != null) reset()
            return null
        }
        val track = metadata.let {
            val id = if (allowUriFallback) it.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty() else ""
            if (id.isNotBlank()) ArtworkTrack(id, null, null, null)
            else ArtworkTrack(id, it.getString(MediaMetadata.METADATA_KEY_TITLE),
                it.getString(MediaMetadata.METADATA_KEY_ARTIST), it.getString(MediaMetadata.METADATA_KEY_ALBUM))
        }
        if (track != sessionTrack || sessionAllowsUri != allowUriFallback) reset()
        val raw = runCatching {
            metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
        }.getOrNull()?.takeUnless { it.isRecycled }
        val uris = if (allowUriFallback && raw == null) SessionArtworkLoader.uris(metadata) else emptyList()
        val keepCurrentArtwork = allowUriFallback && (track.mediaId.isNotBlank() || !track.title.isNullOrBlank())
        // Partial metadata for an identified track must not retire its accepted or pending cover.
        if (keepCurrentArtwork && raw == null && uris.isEmpty()) return currentArtwork

        val retryDelay = if (raw == null && metadata !== cachedMetadata && uris.isNotEmpty() &&
            uris == ultimaCaratulaUris && retryUriAfterMs > 0L
        ) {
            (retryUriAfterMs - elapsedRealtimeMs()).coerceAtLeast(0L).also { clearRequest() }
        } else 0L
        return requestArtwork(raw, scope, uris, keepCurrentArtwork) { candidates ->
            if (retryDelay > 0L) delay(retryDelay)
            loadUri(candidates)
        }.also {
            sessionTrack = track
            sessionAllowsUri = allowUriFallback
            if (metadata !== sessionMetadata?.get()) sessionMetadata = WeakReference(metadata)
            ultimaCaratulaMetadata = metadata.takeIf { job != null }
        }
    }

    /** URI loaders transfer an owned, bounded image; published output belongs to consumers. */
    fun artwork(
        src: Bitmap?, scope: CoroutineScope,
        uris: List<String> = emptyList(),
        loadUri: suspend (List<String>) -> Bitmap? = { null }
    ): Bitmap? = requestArtwork(src?.takeUnless { it.isRecycled }, scope, uris, false, loadUri)

    private fun requestArtwork(
        raw: Bitmap?,
        scope: CoroutineScope,
        uris: List<String>,
        keepCurrentArtwork: Boolean,
        loadUri: suspend (List<String>) -> Bitmap?
    ): Bitmap? {
        if (raw == null && uris.isEmpty()) { reset(); return null }
        if (raw != null && matches(raw) && (hasReusableRequest || hasSettledArtwork))
            return ultimaCaratulaProcesada
        // A failed URI is retried on metadata/context change, never on every playback tick.
        if (raw == null && ultimaCaratulaRaw == null && ultimaCaratulaUris == uris && hasReusableRequest)
            return ultimaCaratulaProcesada
        if (keepCurrentArtwork) clearRequest() else reset()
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
                output?.prepareToDraw()
                withContext(deliveryDispatcher) {
                    if (token === request && (raw == null || (!raw.isRecycled && raw.generationId == generation &&
                        raw.width == width && raw.height == height))
                    ) {
                        ultimaCaratulaMetadata = null
                        job = null
                        if (output != null) {
                            ultimaCaratulaProcesada = output
                            output = null
                            onReady()
                        } else if (requestedUris.isNotEmpty()) {
                            retryUriAfterMs = elapsedRealtimeMs() + URI_RETRY_DELAY_MS
                        }
                    } else if (token === request) {
                        clearRequest()
                    }
                }
            } finally {
                output?.recycle()
            }
        }
        job?.start()
        return currentArtwork
    }

    /** Blocking conversion for cached scaling tests or synchronous callers. */
    fun scale(src: Bitmap?): Bitmap? {
        if (src == null || src.isRecycled) { reset(); return null }
        if (matches(src)) return ultimaCaratulaProcesada
        reset()
        remember(src)
        val converted = try { convert(src) }
            catch (_: RuntimeException) { null }
            catch (_: OutOfMemoryError) { null }
        return converted.also { ultimaCaratulaProcesada = it }
    }

    fun reset() {
        clearRequest()
        ultimaCaratulaProcesada = null
        sessionMetadata = null
        sessionTrack = null
        sessionAllowsUri = false
    }

    private fun clearRequest() {
        token = null
        job?.cancel()
        job = null
        ultimaCaratulaRaw = null
        ultimaCaratulaMetadata = null
        ultimaCaratulaGeneration = -1
        ultimaCaratulaWidth = -1
        ultimaCaratulaHeight = -1
        ultimaCaratulaUris = emptyList()
        retryUriAfterMs = 0L
    }

    private fun matches(src: Bitmap): Boolean = ultimaCaratulaRaw?.get() === src &&
        src.generationId == ultimaCaratulaGeneration && src.width == ultimaCaratulaWidth &&
        src.height == ultimaCaratulaHeight

    private fun remember(src: Bitmap) {
        ultimaCaratulaRaw = WeakReference(src)
        ultimaCaratulaGeneration = src.generationId
        ultimaCaratulaWidth = src.width
        ultimaCaratulaHeight = src.height
    }

    internal companion object {
        // Covers the ~538px artwork widget without upscaling on supported head units.
        const val MAX_CARATULA_PX = 640
        const val URI_RETRY_DELAY_MS = 2_000L
        val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)

        internal fun convert(src: Bitmap): Bitmap? {
            if (src.width <= 0 || src.height <= 0) return null
            if (src.width <= MAX_CARATULA_PX && src.height <= MAX_CARATULA_PX) {
                src.copy(Bitmap.Config.RGB_565, false)?.let { return it }
                if (src.config != Bitmap.Config.HARDWARE) return null
                val readback = src.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                return try {
                    readback.copy(Bitmap.Config.RGB_565, false)
                } finally {
                    readback.recycle()
                }
            }
            var tempSoftware: Bitmap? = null
            val source = if (src.config == Bitmap.Config.HARDWARE) {
                (src.copy(Bitmap.Config.RGB_565, false) ?: src.copy(Bitmap.Config.ARGB_8888, false))
                    ?.also { tempSoftware = it }
                    ?: return null
            } else src
            val ratio = MAX_CARATULA_PX.toFloat() / maxOf(src.width, src.height)
            val width = (src.width * ratio).toInt().coerceAtLeast(1)
            val height = (src.height * ratio).toInt().coerceAtLeast(1)
            val output = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
            try {
                Canvas(output).drawBitmap(source, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), SCALE_PAINT)
                return output
            } catch (failure: Throwable) {
                output.recycle()
                throw failure
            } finally {
                tempSoftware?.recycle()
            }
        }
    }
}

package com.ruben.launcherruby.features.music.artwork

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.net.Uri
import android.os.CancellationSignal
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.spotify.SpotifyServices
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.buffer
import okio.source

/** Session fallback IO only; AlbumArtProcessor owns replacement and publication. */
internal class SessionArtworkLoader(
    context: Context,
    openLocal: ((Uri, CancellationSignal) -> AssetFileDescriptor?)? = null
) {
    private val application = context.applicationContext
    private val openLocal = openLocal ?: { uri: Uri, signal: CancellationSignal ->
        application.contentResolver.openAssetFileDescriptor(uri, "r", signal)
    }
    private val remote by lazy { SpotifyServices.get(application).artwork }

    suspend fun load(profile: String, generation: Long, uris: List<String>): Bitmap? {
        for (value in SessionArtworkUriPolicy.candidates(uris)) {
            var owned: Bitmap? = null
            try {
                if (value.startsWith("https:", ignoreCase = true)) {
                    val cached = remote.load(profile, generation, value, 512) ?: continue
                    withContext(DispatcherProvider.artwork) {
                        owned = cached.copy(Bitmap.Config.RGB_565, false)
                    }
                } else {
                    val bytes = readLocal(value) ?: continue
                    withContext(DispatcherProvider.artwork) { owned = remote.decode(bytes, 640) }
                }
                currentCoroutineContext().ensureActive()
                if (owned != null) return owned.also { owned = null }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: IOException) {
                // Missing/offline artwork falls through to the next advertised URI.
            } catch (_: RuntimeException) {
                // Providers may deny access or disappear after publishing metadata.
            } catch (_: OutOfMemoryError) {
                return null
            } finally { owned?.recycle() }
        }
        return null
    }

    private suspend fun readLocal(value: String): ByteArray? = withContext(DispatcherProvider.network) {
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            val stream = AtomicReference<InputStream?>()
            continuation.invokeOnCancellation {
                signal.cancel()
                runCatching { stream.getAndSet(null)?.close() }
            }
            try {
                val result = openLocal(Uri.parse(value), signal)?.use { asset ->
                    asset.createInputStream().use { input ->
                        stream.set(input)
                        signal.throwIfCanceled()
                        input.source().buffer().use { source ->
                            val bytes = Buffer()
                            while (bytes.size <= MAX_BYTES) {
                                signal.throwIfCanceled()
                                if (source.read(bytes, minOf(8192L, MAX_BYTES + 1 - bytes.size)) == -1L) break
                            }
                            if (bytes.size <= MAX_BYTES) bytes.readByteArray() else null
                        }
                    }
                }
                if (continuation.isActive) continuation.resume(result)
            } catch (failure: Exception) {
                if (continuation.isActive) continuation.resumeWithException(failure)
            } finally { stream.set(null) }
        }
    }

    companion object {
        private const val MAX_BYTES = 2L * 1024 * 1024

        fun uris(metadata: MediaMetadata?): List<String> = SessionArtworkUriPolicy.candidates(listOf(
            metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI),
            metadata?.getString(MediaMetadata.METADATA_KEY_ART_URI),
            metadata?.getString("com.spotify.music.extra.ART_HTTPS_URI"),
            metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
        ))
    }
}

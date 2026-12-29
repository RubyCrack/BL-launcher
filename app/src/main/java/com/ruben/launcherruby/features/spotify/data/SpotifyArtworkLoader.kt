package com.ruben.launcherruby.features.spotify.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer

/** Caller-owned work; cached images may remain displayed after their cache entry is evicted. */
internal class SpotifyArtworkLoader(
    context: Context,
    private val callFactory: Call.Factory? = null
) {
    private data class Key(val profile: String, val generation: Long, val epoch: Long, val url: String, val size: Int)
    private data class ProfileDiskClient(val disk: Cache, val client: OkHttpClient)
    private val application = context.applicationContext
    private val lock = Any()
    private var memoryRevision = 0L
    private val epochs = mutableMapOf<String, Long>()
    private val calls = mutableMapOf<String, MutableSet<Call>>()
    private val purges = mutableMapOf<String, Job>()
    private val diskClients = ConcurrentHashMap<String, ProfileDiskClient>()
    private val permits = Semaphore(2)
    private val memory = object : LruCache<Key, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: Bitmap): Int = value.allocationByteCount
    }

    // `generation` scopes cached entries to the caller's Spotify account session.
    suspend fun load(profileId: String, generation: Long, url: String, sizePx: Int): Bitmap? {
        if (!ProfilePrefsManager.PROFILES.contains(profileId) || sizePx <= 0) return null
        val address = allowedUrl(url) ?: return null
        val key: Key
        val revision: Long
        synchronized(lock) {
            key = Key(profileId, generation, epochs[profileId] ?: 0L, address.toString(), sizePx.coerceAtMost(512))
            memory.get(key)?.let { return it }
            revision = memoryRevision
        }
        return withContext(DispatcherProvider.network) {
            try {
                permits.withPermit {
                    currentCoroutineContext().ensureActive()
                    synchronized(lock) {
                        if (!current(key)) return@withPermit null
                        memory.get(key)?.let { return@withPermit it }
                    }
                    val bytes = download(key, address) ?: return@withPermit null
                    var decoded: Bitmap? = null
                    try {
                        withContext(DispatcherProvider.artwork) {
                            decoded = decode(bytes, key.size)
                        }
                        val image = decoded ?: return@withPermit null
                        currentCoroutineContext().ensureActive()
                        synchronized(lock) {
                            if (!current(key)) return@withPermit null
                            // Deliver to the waiting view, but respect a trim that ran during decode.
                            if (revision == memoryRevision) memory.put(key, image)
                            image.also { decoded = null }
                        }
                    } finally { decoded?.recycle() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            } catch (_: OutOfMemoryError) {
                null
            }
        }
    }

    fun trimMemory() = synchronized(lock) {
        memoryRevision++
        memory.evictAll()
    }

    fun invalidate(profileId: String) {
        val pending = synchronized(lock) {
            epochs[profileId] = (epochs[profileId] ?: 0L) + 1L
            memory.snapshot().keys.filter { it.profile == profileId }.forEach(memory::remove)
            val previous = purges[profileId]
            val purge = diskStorageScope.launch(start = CoroutineStart.LAZY) {
                previous?.join()
                val removed = diskClients.remove(profileId)
                removed?.disk?.let { runCatching { it.delete() } }
                deleteProfileDiskDir(application, profileId)
            }
            purges[profileId] = purge
            purge.start()
            calls.remove(profileId)?.toList().orEmpty()
        }
        pending.forEach(Call::cancel)
    }

    private suspend fun clientForProfile(key: Key): Call.Factory? {
        synchronized(lock) { purges[key.profile] }?.join()
        callFactory?.let { return it }
        return withContext(DispatcherProvider.storage) {
            // Single-threaded DispatcherProvider.storage serializes DiskLruCache creation with invalidate().
            if (!synchronized(lock) { current(key) }) return@withContext null
            diskClients[key.profile]?.let { return@withContext it.client }
            val cacheDir = File(File(application.cacheDir, "spotify-artwork"), key.profile)
            val cache = Cache(cacheDir, 8L * 1024 * 1024)
            if (!synchronized(lock) { current(key) }) {
                runCatching { cache.delete() }
                return@withContext null
            }
            val created = ProfileDiskClient(cache, SpotifyHttpClient.CLIENT.newBuilder().cache(cache).build())
            diskClients[key.profile] = created
            created.client
        }
    }

    private fun current(key: Key): Boolean = key.epoch == (epochs[key.profile] ?: 0L)

    private suspend fun download(key: Key, url: HttpUrl): ByteArray? {
        val factory = clientForProfile(key) ?: return null
        return suspendCancellableCoroutine { continuation ->
            val request = Request.Builder().url(url)
                .cacheControl(CacheControl.Builder().maxAge(6, TimeUnit.HOURS).build()).build()
            val call = factory.newCall(request)
            synchronized(lock) {
                if (!current(key)) { continuation.resume(null); return@suspendCancellableCoroutine }
                calls.getOrPut(key.profile) { mutableSetOf() }.add(call)
            }
            fun unregister() = synchronized(lock) {
                calls[key.profile]?.let { active -> if (active.remove(call) && active.isEmpty()) calls.remove(key.profile) }
            }
            continuation.invokeOnCancellation { call.cancel(); unregister() }
            try {
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        unregister()
                        if (continuation.isActive) continuation.resume(null)
                    }
                    override fun onResponse(call: Call, response: Response) {
                        var bytes: ByteArray? = null
                        try {
                            response.use {
                                if (!continuation.isActive || !it.isSuccessful) return@use
                                val body = it.body ?: return@use
                                if (body.contentLength() > MAX_BYTES) return@use
                                if (body.contentType()?.type?.let { type -> type != "image" } == true) return@use
                                val source = body.source()
                                val buffer = Buffer()
                                while (buffer.size <= MAX_BYTES && source.read(buffer, minOf(8192L, MAX_BYTES + 1 - buffer.size)) != -1L) {
                                    if (!continuation.isActive) return@use
                                }
                                if (buffer.size <= MAX_BYTES) bytes = buffer.readByteArray()
                            }
                        } catch (_: IOException) {
                            // Failed images use the ordinary placeholder; no retry loop.
                        } catch (_: RuntimeException) {
                            bytes = null
                        } catch (_: OutOfMemoryError) {
                            bytes = null
                        } finally {
                            unregister()
                            if (continuation.isActive) continuation.resume(bytes)
                        }
                    }
                })
            } catch (_: RuntimeException) {
                unregister()
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    private fun allowedUrl(value: String): HttpUrl? = value.toHttpUrlOrNull()?.takeIf { url ->
        url.scheme == "https" && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            listOf("scdn.co", "spotifycdn.com", "spotifycdn.net").any { url.host == it || url.host.endsWith(".$it") }
    }

    internal fun decode(bytes: ByteArray, target: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width !in 1..8192 || height !in 1..8192 || width.toLong() * height > 16_777_216L) return null
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= target) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565; inScaled = false
        }) ?: return null
        if (maxOf(bitmap.width, bitmap.height) <= target && bitmap.config == Bitmap.Config.RGB_565) return bitmap
        try {
            val ratio = (target.toFloat() / maxOf(bitmap.width, bitmap.height)).coerceAtMost(1f)
            val scaled = Bitmap.createBitmap((bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1), Bitmap.Config.RGB_565)
            try {
                Canvas(scaled).drawBitmap(bitmap, null, RectF(0f, 0f, scaled.width.toFloat(), scaled.height.toFloat()),
                    Paint(Paint.FILTER_BITMAP_FLAG))
                return scaled
            } catch (failure: Throwable) { scaled.recycle(); throw failure }
        } finally { bitmap.recycle() }
    }

    internal companion object {
        private const val MAX_BYTES = 2L * 1024 * 1024
        private val diskStorageScope = CoroutineScope(SupervisorJob() + DispatcherProvider.storage)

        fun deleteProfileDiskDir(context: Context, profileId: String) {
            runCatching {
                val root = File(context.applicationContext.cacheDir, "spotify-artwork")
                File(root, profileId).deleteRecursively()
                // Clean any legacy top-level OkHttp files outside profile subdirectories.
                root.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
            }
        }
    }
}

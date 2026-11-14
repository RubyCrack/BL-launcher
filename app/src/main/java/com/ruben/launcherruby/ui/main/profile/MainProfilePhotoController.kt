package com.ruben.launcherruby.ui.main.profile

import android.graphics.Bitmap
import android.widget.ImageView
import androidx.annotation.DrawableRes
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.ui.common.image.ImageDecode
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ProfilePhotoSlot {
    PAPA,
    RUBEN
}

internal data class ProfilePhotoSource(
    val path: String,
    val modifiedMs: Long,
    val sizeBytes: Long,
    val targetPx: Int
)

internal class MainProfilePhotoController(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = DispatcherProvider.artwork,
    private val decode: (String, Int) -> Bitmap? = ImageDecode::decodeForDisplay
) {
    private data class CacheEntry(
        val source: ProfilePhotoSource,
        val bitmap: Bitmap
    )

    private val generations = LongArray(ProfilePhotoSlot.values().size)
    private val jobs = arrayOfNulls<Job>(ProfilePhotoSlot.values().size)
    private val cache = arrayOfNulls<CacheEntry>(ProfilePhotoSlot.values().size)
    private data class Request(val path: String?, val targetPx: Int, val target: ImageView)
    private val pending = arrayOfNulls<Request>(ProfilePhotoSlot.values().size)

    fun show(
        slot: ProfilePhotoSlot,
        path: String?,
        targetPx: Int,
        imageView: ImageView,
        @DrawableRes fallbackRes: Int,
        targetIsCurrent: () -> Boolean
    ) {
        if (path == null || targetPx <= 0) {
            // Detach the ImageView from any cached bitmap before recycling it.
            if (targetIsCurrent()) imageView.setImageResource(fallbackRes)
            cancel(slot)
            return
        }
        val request = Request(path, targetPx, imageView)
        if (pending[slot.ordinal] == request && jobs[slot.ordinal]?.isActive == true) return
        jobs[slot.ordinal]?.cancel()
        generations[slot.ordinal]++
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            var decoded: Bitmap? = null
            try {
                val source = withContext(ioDispatcher) { sourceFor(path, targetPx) }
                if (source == null) {
                    if (targetIsCurrent()) replaceWithFallback(slot, imageView, fallbackRes)
                    return@launch
                }
                val generation = ++generations[slot.ordinal]
                val cached = cache[slot.ordinal]
                if (cached != null && cached.source == source && !cached.bitmap.isRecycled) {
                    if (targetIsCurrent()) imageView.setImageBitmap(cached.bitmap)
                    return@launch
                }
                val currentSource = withContext(ioDispatcher) {
                    decoded = decode(source.path, source.targetPx)
                    sourceFor(path, targetPx)
                }
                if (generations[slot.ordinal] != generation || currentSource != source || !targetIsCurrent()) {
                    return@launch
                }
                val bitmap = decoded
                if (bitmap == null) {
                    replaceWithFallback(slot, imageView, fallbackRes)
                    return@launch
                }
                val previous = cache[slot.ordinal]
                cache[slot.ordinal] = CacheEntry(source, bitmap)
                decoded = null
                imageView.setImageBitmap(bitmap)
                previous?.bitmap?.takeIf { it !== bitmap && !it.isRecycled }?.recycle()
            } finally {
                decoded?.recycle()
                if (jobs[slot.ordinal] === job) {
                    jobs[slot.ordinal] = null
                    pending[slot.ordinal] = null
                }
            }
        }
        pending[slot.ordinal] = request
        jobs[slot.ordinal] = job
        job.start()
    }

    fun release() {
        ProfilePhotoSlot.values().forEach { slot ->
            jobs[slot.ordinal]?.cancel()
            jobs[slot.ordinal] = null
            pending[slot.ordinal] = null
            generations[slot.ordinal]++
            recycleCache(slot)
        }
    }

    private fun cancel(slot: ProfilePhotoSlot) {
        jobs[slot.ordinal]?.cancel()
        jobs[slot.ordinal] = null
        pending[slot.ordinal] = null
        generations[slot.ordinal]++
        recycleCache(slot)
    }

    private fun replaceWithFallback(
        slot: ProfilePhotoSlot,
        imageView: ImageView,
        @DrawableRes fallbackRes: Int
    ) {
        imageView.setImageResource(fallbackRes)
        recycleCache(slot)
    }

    private fun recycleCache(slot: ProfilePhotoSlot) {
        cache[slot.ordinal]?.bitmap?.takeIf { !it.isRecycled }?.recycle()
        cache[slot.ordinal] = null
    }

    private fun sourceFor(path: String?, targetPx: Int): ProfilePhotoSource? {
        if (path == null || targetPx <= 0) return null
        val file = File(path)
        if (!file.isFile) return null
        return ProfilePhotoSource(
            path = path,
            modifiedMs = file.lastModified(),
            sizeBytes = file.length(),
            targetPx = targetPx
        )
    }
}

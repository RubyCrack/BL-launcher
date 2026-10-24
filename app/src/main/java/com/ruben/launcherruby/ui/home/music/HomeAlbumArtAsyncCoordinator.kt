package com.ruben.launcherruby.ui.home.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotKey
import com.ruben.launcherruby.features.music.artwork.AlbumArtSnapshotStore
import com.ruben.launcherruby.hardware.apps.AppIconCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class HomeAlbumArtAsyncCoordinator(
    private val scope: CoroutineScope,
    private val readSnapshotValue: suspend (AlbumArtSnapshotKey) -> Bitmap?,
    private val writeSnapshotValue: suspend (AlbumArtSnapshotKey, Bitmap) -> Boolean,
    private val cachedRadioIcon: (String) -> Drawable?,
    private val loadRadioIconValue: suspend (String) -> Drawable?,
    private val requests: HomeAlbumArtAsyncRequestState = HomeAlbumArtAsyncRequestState(),
    private val snapshotWrites: HomeAlbumArtSnapshotWriteState = HomeAlbumArtSnapshotWriteState(),
    private val radioIconDispatcher: CoroutineDispatcher = DispatcherProvider.telemetry
) {
    private data class RadioDelivery(
        val ticket: HomeAlbumArtAsyncRequestState.Ticket,
        val request: HomeAlbumArtRadioRequest,
        val canDeliver: () -> Boolean,
        val onReady: (Drawable?) -> Unit
    )

    private var snapshotReadJob: Job? = null
    private var snapshotWriteJob: Job? = null
    private var radioIconJob: Job? = null
    private var radioDelivery: RadioDelivery? = null
    private var fallbackJob: Job? = null
    private var destroyed = false

    val hasPendingRadioIcon: Boolean
        get() = requests.hasPendingRadio

    fun readSnapshot(
        key: AlbumArtSnapshotKey,
        canDeliver: () -> Boolean,
        onReady: (Bitmap) -> Unit
    ) {
        if (destroyed) return
        val ticket = requests.begin(HomeAlbumArtAsyncSlot.SNAPSHOT_READ)
        snapshotReadJob?.cancel()
        snapshotReadJob = scope.launch {
            val bitmap = runSafely(null) { readSnapshotValue(key) } ?: return@launch
            if (requests.isCurrent(ticket) && canDeliver() && !destroyed) {
                onReady(bitmap)
            } else if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    fun cancelSnapshotRead() {
        requests.cancel(HomeAlbumArtAsyncSlot.SNAPSHOT_READ)
        snapshotReadJob?.cancel()
        snapshotReadJob = null
    }

    fun writeSnapshot(write: HomeAlbumArtSnapshotWrite, bitmap: Bitmap) {
        if (destroyed) return
        val reservation = snapshotWrites.begin(write) ?: return
        snapshotWriteJob?.cancel()
        snapshotWriteJob = scope.launch {
            var success = false
            try {
                success = runSafely(false) { writeSnapshotValue(write.key, bitmap) }
            } finally {
                snapshotWrites.complete(reservation, success)
            }
        }
    }

    fun requestRadioIcon(
        request: HomeAlbumArtRadioRequest,
        canDeliver: () -> Boolean,
        onReady: (Drawable?) -> Unit
    ) {
        if (destroyed) return
        val ticket = requests.beginRadio(request)
        if (ticket == null) {
            val activeDelivery = radioDelivery ?: return
            if (requests.isCurrent(activeDelivery.ticket)) {
                radioDelivery = activeDelivery.copy(
                    request = request,
                    canDeliver = canDeliver,
                    onReady = onReady
                )
            }
            return
        }
        radioIconJob?.cancel()
        radioDelivery = RadioDelivery(ticket, request, canDeliver, onReady)
        radioIconJob = scope.launch {
            try {
                val icon = runSafely(null) { cachedRadioIcon(request.packageName) }
                    ?: runSafely(null) {
                        withContext(radioIconDispatcher) {
                            loadRadioIconValue(request.packageName)
                        }
                    }
                val delivery = radioDelivery
                if (
                    delivery?.ticket === ticket &&
                    requests.currentRadioRequest(ticket) == delivery.request &&
                    delivery.canDeliver() &&
                    !destroyed
                ) {
                    delivery.onReady(icon)
                }
            } finally {
                requests.completeRadio(ticket)
                if (radioDelivery?.ticket === ticket) radioDelivery = null
            }
        }
    }

    fun cancelRadioIcon() {
        requests.cancel(HomeAlbumArtAsyncSlot.RADIO_ICON)
        radioDelivery = null
        radioIconJob?.cancel()
        radioIconJob = null
    }

    fun scheduleFallback(
        delayMs: Long,
        canDeliver: () -> Boolean,
        onFallback: () -> Unit
    ) {
        if (destroyed) return
        fallbackJob?.cancel()
        val ticket = requests.begin(HomeAlbumArtAsyncSlot.FALLBACK)
        fallbackJob = scope.launch {
            delay(delayMs)
            if (requests.isCurrent(ticket) && canDeliver() && !destroyed) {
                onFallback()
            }
        }
    }

    fun cancelFallback() {
        fallbackJob?.cancel()
        fallbackJob = null
        requests.cancel(HomeAlbumArtAsyncSlot.FALLBACK)
    }

    fun onTrimMemory() {
        cancelSnapshotRead()
        snapshotWriteJob?.cancel()
        snapshotWriteJob = null
        snapshotWrites.onTrimMemory()
    }

    fun onDestroy() {
        destroyed = true
        radioDelivery = null
        snapshotReadJob?.cancel()
        snapshotWriteJob?.cancel()
        radioIconJob?.cancel()
        fallbackJob?.cancel()
        snapshotReadJob = null
        snapshotWriteJob = null
        radioIconJob = null
        fallbackJob = null
        requests.cancelAll()
    }

    private suspend fun <T> runSafely(defaultValue: T, operation: suspend () -> T): T =
        runCatching { operation() }.getOrElse { error ->
            if (error is CancellationException) throw error
            defaultValue
        }

    companion object {
        fun create(context: Context, scope: CoroutineScope): HomeAlbumArtAsyncCoordinator {
            val appContext = context.applicationContext
            val store = AlbumArtSnapshotStore(appContext)
            return HomeAlbumArtAsyncCoordinator(
                scope = scope,
                readSnapshotValue = store::read,
                writeSnapshotValue = store::write,
                cachedRadioIcon = { AppIconCache[it] },
                loadRadioIconValue = { packageName -> AppIconCache.load(appContext, packageName) }
            )
        }
    }
}

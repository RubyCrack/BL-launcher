package com.ruben.launcherruby.ui.home.music

import androidx.annotation.MainThread
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates decorative album-art work owned by [HomeAlbumArtController].
 *
 * Integration invokes every mutable entry point from `lifecycleScope` on Main. Producers run on
 * [workerDispatcher]; ticket validation, [HomeAlbumArtVisualEffectsState.completePalette], and
 * callbacks run on [deliveryDispatcher], which is Main in production.
 */
internal class HomeAlbumArtVisualEffectsController(
    private val scope: CoroutineScope,
    private val workerDispatcher: CoroutineDispatcher = DispatcherProvider.default,
    private val deliveryDispatcher: CoroutineDispatcher = DispatcherProvider.mainImmediate,
    private val state: HomeAlbumArtVisualEffectsState = HomeAlbumArtVisualEffectsState()
) {
    private var paletteJob: Job? = null
    private var pendingDelivery: PaletteDelivery? = null
    private var paletteTicket: HomeAlbumArtVisualEffectTicket? = null
    private var cachedPaletteDeliveryGeneration = 0L
    private var destroyed = false

    @MainThread
    fun requestPalette(
        identity: ArtworkIdentity,
        produce: suspend () -> HomePaletteExtractor.Result?,
        canDeliver: () -> Boolean,
        onReady: (HomePaletteExtractor.Result) -> Unit
    ) {
        // Keep the expensive producer; presentation may have a newer acceptance predicate/callback.
        if (paletteTicket?.identity == identity && paletteJob?.isActive == true) {
            pendingDelivery = PaletteDelivery(canDeliver, onReady)
            return
        }
        when (val request = state.beginPalette(identity)) {
            is HomeAlbumArtPaletteRequest.Cached -> deliverCachedPalette(
                result = request.result,
                canDeliver = canDeliver,
                onReady = onReady
            )

            is HomeAlbumArtPaletteRequest.Start -> {
                val ticket = request.ticket
                paletteTicket = ticket
                pendingDelivery = PaletteDelivery(canDeliver, onReady)
                cachedPaletteDeliveryGeneration++
                paletteJob?.cancel()
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        val result = runSafely(null) {
                            withContext(workerDispatcher) { produce() }
                        } ?: return@launch
                        withContext(deliveryDispatcher) {
                            if (
                                paletteTicket === ticket &&
                                state.completePalette(ticket, result)
                            ) {
                                val latestDelivery = pendingDelivery
                                // The producer is complete. Reentrant requests must use the cache,
                                // rather than joining work that can no longer publish again.
                                paletteTicket = null
                                paletteJob = null
                                pendingDelivery = null
                                if (latestDelivery?.canDeliver?.invoke() == true &&
                                    state.isCurrent(ticket)
                                ) {
                                    latestDelivery.onReady(result)
                                }
                            }
                        }
                    } finally {
                        if (paletteTicket === ticket) {
                            paletteJob = null
                            paletteTicket = null
                            pendingDelivery = null
                        }
                    }
                }
                // Main.immediate may run callbacks before launch returns. Install ownership first.
                paletteJob = job
                job.start()
            }

            HomeAlbumArtPaletteRequest.Rejected -> Unit
        }
    }

    @MainThread
    fun cancelPalette() {
        state.cancelPalette()
        paletteTicket = null
        pendingDelivery = null
        cachedPaletteDeliveryGeneration++
        paletteJob?.cancel()
        paletteJob = null
    }

    @MainThread
    fun onPause() {
        state.onPause()
        cancelPalette()
    }

    @MainThread
    fun onResume() {
        state.onResume()
    }

    @MainThread
    fun onMemoryPressure() {
        state.onMemoryPressure()
        cancelPalette()
    }

    @MainThread
    fun onDestroy() {
        destroyed = true
        state.onDestroy()
        cancelPalette()
    }

    private fun deliverCachedPalette(
        result: HomePaletteExtractor.Result,
        canDeliver: () -> Boolean,
        onReady: (HomePaletteExtractor.Result) -> Unit
    ) {
        cancelPalette()
        val deliveryGeneration = ++cachedPaletteDeliveryGeneration
        scope.launch(deliveryDispatcher) {
            if (!destroyed && deliveryGeneration == cachedPaletteDeliveryGeneration &&
                canDeliver() && !destroyed && deliveryGeneration == cachedPaletteDeliveryGeneration
            ) {
                onReady(result)
            }
        }
    }

    private data class PaletteDelivery(
        val canDeliver: () -> Boolean,
        val onReady: (HomePaletteExtractor.Result) -> Unit
    )

    private suspend fun <T> runSafely(defaultValue: T, operation: suspend () -> T): T =
        try {
            operation()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            defaultValue
        }
}

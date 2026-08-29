package com.ruben.launcherruby.ui.home.music

import android.graphics.Bitmap
import androidx.annotation.MainThread
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.ui.views.BlurOperationDispatcher
import com.ruben.launcherruby.ui.views.BlurOperationHandle
import com.ruben.launcherruby.ui.views.BlurUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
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
    private val blurOperations: BlurOperationDispatcher = BlurUtils.operationDispatcher,
    private val state: HomeAlbumArtVisualEffectsState = HomeAlbumArtVisualEffectsState()
) {
    private var auraOperation: BlurOperationHandle? = null
    private var paletteJob: Job? = null
    private var auraTicket: HomeAlbumArtVisualEffectTicket? = null
    private var paletteTicket: HomeAlbumArtVisualEffectTicket? = null
    private var cachedPaletteDeliveryGeneration = 0L
    private var destroyed = false

    @MainThread
    fun requestAura(
        identity: ArtworkIdentity,
        produce: suspend () -> Bitmap?,
        canDeliver: () -> Boolean,
        onReady: (Bitmap) -> Unit
    ) {
        val ticket = state.beginAura(identity) ?: return
        auraTicket = ticket
        auraOperation?.cancel()
        auraOperation = blurOperations.submit(onFailure = ::reportFailure) {
            val aura = runSafely(null) {
                withContext(workerDispatcher) { produce() }
            } ?: return@submit
            ensureActive()
            withContext(deliveryDispatcher) {
                if (auraTicket === ticket && state.isCurrent(ticket) && canDeliver()) {
                    onReady(aura)
                }
            }
        }
    }

    @MainThread
    fun requestPalette(
        identity: ArtworkIdentity,
        produce: suspend () -> HomePaletteExtractor.Result?,
        canDeliver: () -> Boolean,
        onReady: (HomePaletteExtractor.Result) -> Unit
    ) {
        when (val request = state.beginPalette(identity)) {
            is HomeAlbumArtPaletteRequest.Cached -> deliverCachedPalette(
                result = request.result,
                canDeliver = canDeliver,
                onReady = onReady
            )

            is HomeAlbumArtPaletteRequest.Start -> {
                val ticket = request.ticket
                paletteTicket = ticket
                cachedPaletteDeliveryGeneration++
                paletteJob?.cancel()
                paletteJob = scope.launch {
                    try {
                        val result = runSafely(null) {
                            withContext(workerDispatcher) { produce() }
                        } ?: return@launch
                        withContext(deliveryDispatcher) {
                            if (
                                paletteTicket === ticket &&
                                state.completePalette(ticket, result) &&
                                canDeliver()
                            ) {
                                onReady(result)
                            }
                        }
                    } finally {
                        if (paletteTicket === ticket) paletteJob = null
                    }
                }
            }

            HomeAlbumArtPaletteRequest.Rejected -> Unit
        }
    }

    @MainThread
    fun cancelAura() {
        state.cancel(HomeAlbumArtVisualEffectSlot.AURA)
        auraTicket = null
        auraOperation?.cancel()
        auraOperation = null
    }

    @MainThread
    fun cancelPalette() {
        state.cancel(HomeAlbumArtVisualEffectSlot.PALETTE)
        paletteTicket = null
        cachedPaletteDeliveryGeneration++
        paletteJob?.cancel()
        paletteJob = null
    }

    @MainThread
    fun onPause() {
        state.onPause()
        cancelAura()
        cancelPalette()
    }

    @MainThread
    fun onResume() {
        state.onResume()
    }

    @MainThread
    fun onMemoryPressure() {
        state.onMemoryPressure()
        cancelAura()
        cancelPalette()
    }

    @MainThread
    fun onDestroy() {
        destroyed = true
        state.onDestroy()
        cancelAura()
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
            if (!destroyed && deliveryGeneration == cachedPaletteDeliveryGeneration && canDeliver()) {
                onReady(result)
            }
        }
    }

    private suspend fun <T> runSafely(defaultValue: T, operation: suspend () -> T): T =
        try {
            operation()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            defaultValue
        }

    private fun reportFailure(failure: Throwable) {
        scope.launch(deliveryDispatcher) { throw failure }
    }
}

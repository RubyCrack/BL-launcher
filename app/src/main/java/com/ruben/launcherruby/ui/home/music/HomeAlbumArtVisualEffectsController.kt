package com.ruben.launcherruby.ui.home.music

import android.graphics.Bitmap
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class HomeAlbumArtVisualEffectsController(
    private val scope: CoroutineScope,
    private val workerDispatcher: CoroutineDispatcher = DispatcherProvider.default,
    private val deliveryDispatcher: CoroutineDispatcher = DispatcherProvider.mainImmediate,
    private val state: HomeAlbumArtVisualEffectsState = HomeAlbumArtVisualEffectsState()
) {
    private var auraJob: Job? = null
    private var paletteJob: Job? = null
    private var auraTicket: HomeAlbumArtVisualEffectTicket? = null
    private var paletteTicket: HomeAlbumArtVisualEffectTicket? = null
    private var cachedPaletteDeliveryGeneration = 0L
    private var destroyed = false

    fun requestAura(
        identity: ArtworkIdentity,
        produce: suspend () -> Bitmap?,
        canDeliver: () -> Boolean,
        onReady: (Bitmap) -> Unit
    ) {
        val ticket = state.beginAura(identity) ?: return
        auraTicket = ticket
        auraJob?.cancel()
        auraJob = scope.launch {
            try {
                val aura = runSafely(null) {
                    withContext(workerDispatcher) { produce() }
                } ?: return@launch
                withContext(deliveryDispatcher) {
                    if (auraTicket === ticket && state.isCurrent(ticket) && canDeliver()) {
                        onReady(aura)
                    }
                }
            } finally {
                if (auraTicket === ticket) auraJob = null
            }
        }
    }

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
                        if (!state.completePalette(ticket, result)) return@launch
                        withContext(deliveryDispatcher) {
                            if (paletteTicket === ticket && state.isCurrent(ticket) && canDeliver()) {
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

    fun cancelAura() {
        auraTicket = null
        auraJob?.cancel()
        auraJob = null
    }

    fun cancelPalette() {
        paletteTicket = null
        cachedPaletteDeliveryGeneration++
        paletteJob?.cancel()
        paletteJob = null
    }

    fun onPause() {
        state.onPause()
        cancelAura()
        cancelPalette()
    }

    fun onResume() {
        state.onResume()
    }

    fun onMemoryPressure() {
        state.onMemoryPressure()
        cancelAura()
        cancelPalette()
    }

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
        runCatching { operation() }.getOrElse { error ->
            if (error is CancellationException) throw error
            defaultValue
        }
}

package com.ruben.launcherruby.ui.home.music

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumArtVisualEffectsControllerTest {

    @Test fun replacingAuraCancelsPreviousProducer() = runBlocking {
        val suspended = CompletableDeferred<Bitmap?>()
        var cancelled = false
        val controller = controller()

        controller.requestAura(
            identity = ArtworkIdentity(1, 1),
            produce = { try { suspended.await() } finally { cancelled = true } },
            canDeliver = { true },
            onReady = {}
        )
        controller.requestAura(
            identity = ArtworkIdentity(2, 1),
            produce = { null },
            canDeliver = { true },
            onReady = {}
        )
        yield()

        assertTrue(cancelled)
    }

    @Test fun paletteCacheAvoidsSecondExtraction() = runBlocking {
        var extractions = 0
        val delivered = mutableListOf<HomePaletteExtractor.Result>()
        val result = HomePaletteExtractor.Result(1, 2, 3)
        val controller = controller()

        repeat(2) {
            controller.requestPalette(
                identity = ArtworkIdentity(1, 1),
                produce = { extractions++; result },
                canDeliver = { true },
                onReady = delivered::add
            )
            yield()
        }

        assertEquals(1, extractions)
        assertEquals(listOf(result, result), delivered)
    }

    @Test fun pausePreservesCacheWhileMemoryPressureClearsIt() = runBlocking {
        var extractions = 0
        val controller = controller()
        val produce = { extractions++; HomePaletteExtractor.Result(1, 2, null) }

        controller.requestPalette(
            identity = ArtworkIdentity(1, 1),
            produce = produce,
            canDeliver = { true },
            onReady = {}
        )
        yield()
        controller.onPause()
        controller.onResume()
        controller.requestPalette(
            identity = ArtworkIdentity(1, 1),
            produce = produce,
            canDeliver = { true },
            onReady = {}
        )
        yield()
        assertEquals(1, extractions)

        controller.onMemoryPressure()
        controller.requestPalette(
            identity = ArtworkIdentity(1, 1),
            produce = produce,
            canDeliver = { true },
            onReady = {}
        )
        yield()
        assertEquals(2, extractions)
    }

    @Test fun cancellationExceptionDoesNotDeliverAura() = runBlocking {
        val delivered = mutableListOf<Bitmap>()
        val controller = controller()

        controller.requestAura(
            identity = ArtworkIdentity(1, 1),
            produce = { throw CancellationException("cancelled") },
            canDeliver = { true },
            onReady = delivered::add
        )
        yield()

        assertTrue(delivered.isEmpty())
    }

    @Test fun destroyRejectsLaterPaletteRequests() = runBlocking {
        var extractions = 0
        val controller = controller()
        controller.onDestroy()

        controller.requestPalette(
            ArtworkIdentity(1, 1),
            produce = { extractions++; HomePaletteExtractor.Result(1, 2, null) },
            canDeliver = { true }
        ) {}
        yield()

        assertEquals(0, extractions)
    }

    private fun controller() = HomeAlbumArtVisualEffectsController(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        workerDispatcher = Dispatchers.Unconfined,
        deliveryDispatcher = Dispatchers.Unconfined
    )
}

package com.ruben.launcherruby.ui.home.music

import android.graphics.Bitmap
import com.ruben.launcherruby.ui.views.BlurOperationDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ArrayDeque
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext

class HomeAlbumArtVisualEffectsControllerTest {

    @Test fun queuedObsoleteAuraProducerCannotEnterBlurWork() = runBlocking {
        val blurDispatcher = QueuedDispatcher()
        val blurOperations = BlurOperationDispatcher(blurDispatcher) {}
        val mutations = mutableListOf<String>()
        val controller = controller(blurOperations = blurOperations)

        controller.requestAura(
            identity = ArtworkIdentity(1, 1),
            produce = { mutations += "obsolete"; null },
            canDeliver = { true },
            onReady = {}
        )
        controller.requestAura(
            identity = ArtworkIdentity(2, 1),
            produce = { mutations += "current"; null },
            canDeliver = { true },
            onReady = {}
        )

        blurDispatcher.runAll()

        assertEquals(listOf("current"), mutations)
    }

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

    @Test fun cancellingPaletteRejectsNonCooperativeResultBeforeItCanCache() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val delivered = mutableListOf<HomePaletteExtractor.Result>()
        val stale = HomePaletteExtractor.Result(1, 2, null)
        val fresh = HomePaletteExtractor.Result(3, 4, null)
        var extractions = 0
        val identity = ArtworkIdentity(1, 1)
        val controller = controller()

        controller.requestPalette(
            identity = identity,
            produce = {
                withContext(NonCancellable) {
                    started.complete(Unit)
                    release.await()
                    stale
                }
            },
            canDeliver = { true },
            onReady = delivered::add
        )
        started.await()
        controller.cancelPalette()
        release.complete(Unit)
        yield()

        controller.requestPalette(
            identity = identity,
            produce = { extractions++; fresh },
            canDeliver = { true },
            onReady = delivered::add
        )
        yield()

        assertEquals(1, extractions)
        assertEquals(listOf(fresh), delivered)
    }

    @Test fun cachedPaletteCallbackIsRejectedAfterDestroy() = runBlocking {
        val deliveryDispatcher = QueuedDispatcher()
        val delivered = mutableListOf<HomePaletteExtractor.Result>()
        val result = HomePaletteExtractor.Result(1, 2, null)
        val identity = ArtworkIdentity(1, 1)
        val controller = controller(deliveryDispatcher = deliveryDispatcher)

        controller.requestPalette(
            identity = identity,
            produce = { result },
            canDeliver = { true },
            onReady = {}
        )
        deliveryDispatcher.runAll()
        controller.requestPalette(
            identity = identity,
            produce = { error("cached palette should not extract") },
            canDeliver = { true },
            onReady = delivered::add
        )
        controller.onDestroy()
        deliveryDispatcher.runAll()

        assertTrue(delivered.isEmpty())
    }

    @Test fun newerPaletteRequestRejectsQueuedCachedDelivery() = runBlocking {
        val deliveryDispatcher = QueuedDispatcher()
        val delivered = mutableListOf<HomePaletteExtractor.Result>()
        val cached = HomePaletteExtractor.Result(1, 2, null)
        val fresh = HomePaletteExtractor.Result(3, 4, null)
        val controller = controller(deliveryDispatcher = deliveryDispatcher)

        controller.requestPalette(
            identity = ArtworkIdentity(1, 1),
            produce = { cached },
            canDeliver = { true },
            onReady = {}
        )
        deliveryDispatcher.runAll()
        controller.requestPalette(
            identity = ArtworkIdentity(1, 1),
            produce = { error("cached palette should not extract") },
            canDeliver = { true },
            onReady = delivered::add
        )
        controller.requestPalette(
            identity = ArtworkIdentity(2, 1),
            produce = { fresh },
            canDeliver = { true },
            onReady = delivered::add
        )

        deliveryDispatcher.runAll()

        assertEquals(listOf(fresh), delivered)
    }

    @Test fun producerAndCallbackUseTheirInjectedDispatchers() = runBlocking {
        val workerDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "album-art-worker")
        }.asCoroutineDispatcher()
        val deliveryDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "album-art-delivery")
        }.asCoroutineDispatcher()
        try {
            val workerThread = CompletableDeferred<String>()
            val deliveryThread = CompletableDeferred<String>()
            val controller = controller(
                workerDispatcher = workerDispatcher,
                deliveryDispatcher = deliveryDispatcher
            )

            controller.requestPalette(
                identity = ArtworkIdentity(1, 1),
                produce = {
                    workerThread.complete(Thread.currentThread().name)
                    HomePaletteExtractor.Result(1, 2, null)
                },
                canDeliver = { true },
                onReady = { deliveryThread.complete(Thread.currentThread().name) }
            )

            assertTrue(workerThread.await().startsWith("album-art-worker"))
            assertTrue(deliveryThread.await().startsWith("album-art-delivery"))
        } finally {
            workerDispatcher.close()
            deliveryDispatcher.close()
        }
    }

    @Test fun errorFromProducerIsNotConvertedToEmptyResult() = runBlocking {
        val expected = AssertionError("fatal")
        val reported = CompletableDeferred<Throwable>()
        val controller = controller(
            scope = CoroutineScope(
                SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, error ->
                    reported.complete(error)
                }
            )
        )

        controller.requestPalette(
            identity = ArtworkIdentity(1, 1),
            produce = { throw expected },
            canDeliver = { true },
            onReady = {}
        )
        yield()

        assertTrue(reported.isCompleted)
        val actual = reported.await()
        assertTrue(actual is AssertionError)
        assertEquals(expected.message, actual.message)
    }

    @Test fun fatalAuraFailureIsReportedWithoutStoppingSerializedBlurWork() = runBlocking {
        val blurDispatcher = QueuedDispatcher()
        val events = mutableListOf<String>()
        val reported = CompletableDeferred<Throwable>()
        val blurOperations = BlurOperationDispatcher(blurDispatcher) {}
        val expected = AssertionError("aura-fatal")
        val controller = controller(
            blurOperations = blurOperations,
            operationFailureReporter = { reported.complete(it) }
        )

        controller.requestAura(
            identity = ArtworkIdentity(1, 1),
            produce = { throw expected },
            canDeliver = { true },
            onReady = {}
        )
        blurOperations.submit(onFailure = { throw it }) { events += "next" }

        blurDispatcher.runAll()

        val actual = reported.await()
        assertTrue(actual is AssertionError)
        assertEquals(expected.message, actual.message)
        assertEquals(listOf("next"), events)
    }

    @Test fun fatalAuraFailureIsReportedWhenLifecycleScopeIsAlreadyCancelled() = runBlocking {
        val blurDispatcher = QueuedDispatcher()
        val reported = CompletableDeferred<Throwable>()
        val lifecycleJob = SupervisorJob().apply { cancel() }
        val expected = AssertionError("post-destroy-fatal")
        val controller = controller(
            scope = CoroutineScope(lifecycleJob + Dispatchers.Unconfined),
            blurOperations = BlurOperationDispatcher(blurDispatcher) {},
            operationFailureReporter = { reported.complete(it) }
        )

        controller.requestAura(
            identity = ArtworkIdentity(1, 1),
            produce = { throw expected },
            canDeliver = { true },
            onReady = {}
        )
        blurDispatcher.runAll()

        assertTrue(reported.isCompleted)
        val actual = reported.await()
        assertTrue(actual is AssertionError)
        assertEquals(expected.message, actual.message)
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

    private fun controller(
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
        workerDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        deliveryDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        blurOperations: BlurOperationDispatcher = BlurOperationDispatcher(Dispatchers.Unconfined) {},
        operationFailureReporter: (Throwable) -> Unit = { throw it }
    ) = HomeAlbumArtVisualEffectsController(
        scope = scope,
        workerDispatcher = workerDispatcher,
        deliveryDispatcher = deliveryDispatcher,
        blurOperations = blurOperations,
        operationFailureReporter = operationFailureReporter
    )

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }
    }
}

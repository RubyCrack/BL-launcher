package com.ruben.launcherruby.ui.home.music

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

    @Test fun repeatedPendingIdentitySharesExtractionAndUsesLatestConsumer() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var extractions = 0
        val delivered = mutableListOf<String>()
        val result = HomePaletteExtractor.Result(1, 2, null)
        val controller = controller()
        controller.requestPalette(ArtworkIdentity(1, 1), produce = {
            extractions++
            started.complete(Unit)
            release.await()
            result
        }, canDeliver = { false }, onReady = { delivered += "old" })
        started.await()
        repeat(20) {
            controller.requestPalette(ArtworkIdentity(1, 1), produce = {
                extractions++
                result
            }, canDeliver = { true }, onReady = { delivered += "latest" })
        }
        assertEquals(1, extractions)
        assertTrue(delivered.isEmpty())
        release.complete(Unit)
        yield()
        assertEquals(listOf("latest"), delivered)
    }

    @Test fun latestPendingPredicateCanRejectResultAndPauseCancelsSharedWork() = runBlocking {
        for (pause in listOf(false, true)) {
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var extractions = 0
            val delivered = mutableListOf<HomePaletteExtractor.Result>()
            val result = HomePaletteExtractor.Result(1, 2, null)
            val controller = controller()
            controller.requestPalette(ArtworkIdentity(1, 1), produce = {
                extractions++
                withContext(NonCancellable) {
                    started.complete(Unit)
                    release.await()
                    result
                }
            }, canDeliver = { true }, onReady = delivered::add)
            started.await()
            controller.requestPalette(ArtworkIdentity(1, 1), produce = {
                error("duplicate pending identity must not extract")
            }, canDeliver = { pause }, onReady = delivered::add)
            if (pause) controller.onPause()
            release.complete(Unit)
            yield()
            assertEquals(1, extractions)
            assertTrue(delivered.isEmpty())
            controller.onResume()
            controller.requestPalette(ArtworkIdentity(1, 1), produce = {
                extractions++
                result
            }, canDeliver = { true }, onReady = delivered::add)
            yield()
            // A rejected presentation may reuse the valid cache; a cancelled producer cannot.
            assertEquals(if (pause) 2 else 1, extractions)
            assertEquals(listOf(result), delivered)
            controller.onDestroy()
        }
    }

    @Test fun completedPaletteAllowsReentrantConsumerToReuseCache() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val delivered = mutableListOf<String>()
        val result = HomePaletteExtractor.Result(1, 2, null)
        val controller = controller()
        controller.requestPalette(ArtworkIdentity(1, 1), produce = {
            started.complete(Unit)
            release.await()
            result
        }, canDeliver = { true }, onReady = {
            delivered += "first"
            controller.requestPalette(ArtworkIdentity(1, 1), produce = {
                error("completed palette must reuse cache")
            }, canDeliver = { true }, onReady = { delivered += "reentrant" })
        })
        started.await()
        release.complete(Unit)
        yield()
        assertEquals(listOf("first", "reentrant"), delivered)
    }

    @Test fun immediateCallbackCannotOverwriteNewPendingJob() = runBlocking {
        val controller = controller()
        val release = CompletableDeferred<Unit>()
        var extractions = 0
        val delivered = mutableListOf<String>()
        try {
            controller.requestPalette(ArtworkIdentity(1, 1),
                produce = { HomePaletteExtractor.Result(1, 2, null) }, canDeliver = { true }) {
                controller.requestPalette(ArtworkIdentity(2, 1), produce = {
                    extractions++
                    release.await()
                    HomePaletteExtractor.Result(3, 4, null)
                }, canDeliver = { true }, onReady = { delivered += "second" })
            }
            controller.requestPalette(ArtworkIdentity(2, 1), produce = {
                extractions++
                HomePaletteExtractor.Result(3, 4, null)
            }, canDeliver = { true }, onReady = { delivered += "latest" })
            assertEquals(1, extractions)
            assertTrue(delivered.isEmpty())
            controller.onPause()
            release.complete(Unit)
            yield()
            assertTrue(delivered.isEmpty())
        } finally {
            controller.onDestroy()
            release.complete(Unit)
        }
    }

    @Test fun predicateCannotPublishAfterRevokingLifecycleOrReplacingRequest() = runBlocking {
        for (cached in listOf(false, true)) {
            for (revoke in listOf("pause", "destroy", "replace")) {
                val controller = controller()
                val result = HomePaletteExtractor.Result(1, 2, null)
                val delivered = mutableListOf<String>()
                if (cached) {
                    controller.requestPalette(ArtworkIdentity(1, 1), { result }, { true }) {}
                    yield()
                }
                controller.requestPalette(ArtworkIdentity(1, 1), { result }, {
                    when (revoke) {
                        "pause" -> controller.onPause()
                        "destroy" -> controller.onDestroy()
                        "replace" -> controller.requestPalette(ArtworkIdentity(2, 1),
                            { result }, { true }) { delivered += "fresh" }
                    }
                    true
                }) { delivered += "stale" }
                yield()
                assertEquals(if (revoke == "replace") listOf("fresh") else emptyList<String>(), delivered)
                controller.onDestroy()
            }
        }
    }

    @Test fun changedBitmapGenerationReplacesPendingExtraction() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val stale = HomePaletteExtractor.Result(1, 2, null)
        val fresh = HomePaletteExtractor.Result(3, 4, null)
        val delivered = mutableListOf<HomePaletteExtractor.Result>()
        val controller = controller()
        controller.requestPalette(ArtworkIdentity(1, 1), produce = {
            withContext(NonCancellable) {
                started.complete(Unit)
                release.await()
                stale
            }
        }, canDeliver = { true }, onReady = delivered::add)
        started.await()
        controller.requestPalette(ArtworkIdentity(1, 2), produce = { fresh },
            canDeliver = { true }, onReady = delivered::add)
        release.complete(Unit)
        yield()
        assertEquals(listOf(fresh), delivered)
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
        deliveryDispatcher: CoroutineDispatcher = Dispatchers.Unconfined
    ) = HomeAlbumArtVisualEffectsController(
        scope = scope,
        workerDispatcher = workerDispatcher,
        deliveryDispatcher = deliveryDispatcher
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

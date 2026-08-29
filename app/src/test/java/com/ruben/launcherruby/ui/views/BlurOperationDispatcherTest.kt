package com.ruben.launcherruby.ui.views

import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlurOperationDispatcherTest {
    @Test
    fun releaseIsQueuedInsteadOfRunningOnTheCaller() {
        val dispatcher = QueuedDispatcher()
        val events = mutableListOf<String>()
        val operations = BlurOperationDispatcher(dispatcher) { events += "release" }

        operations.requestRelease()

        assertTrue(events.isEmpty())
        assertEquals(1, dispatcher.queuedCount)

        dispatcher.runAll()

        assertEquals(listOf("release"), events)
    }

    @Test
    fun cancelledQueuedAuraCannotMutateAndReleaseWaitsForRunningNonCooperativeWork() =
        runBlocking {
            val dispatcher = QueuedDispatcher()
            val events = mutableListOf<String>()
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val buffers = arrayOf("free", "visible")
            val auraBuffers = BlurAuraBufferState().apply { markPresented(1) }
            val operations = BlurOperationDispatcher(dispatcher) { events += "release" }

            val stale = operations.submit(onFailure = { throw it }) {
                val candidate = auraBuffers.nextCandidateIndex()
                events += "stale-start"
                withContext(NonCancellable) {
                    started.complete(Unit)
                    finish.await()
                    buffers[candidate] = "stale"
                    events += "stale-finish"
                }
                ensureActive()
                auraBuffers.markPresented(candidate)
            }
            dispatcher.runNext()
            started.await()

            stale.cancel()
            operations.submit(onFailure = { throw it }) {
                events += "obsolete-mutation"
            }.cancel()
            operations.requestRelease()
            operations.submit(onFailure = { throw it }) {
                val candidate = auraBuffers.nextCandidateIndex()
                events += "fresh-start"
                assertEquals(0, candidate)
                assertEquals("visible", buffers[1])
                buffers[candidate] = "fresh"
                auraBuffers.markPresented(candidate)
                events += "fresh-presented"
            }

            assertEquals(listOf("stale-start"), events)

            finish.complete(Unit)
            dispatcher.runAll()

            assertEquals(
                listOf(
                    "stale-start",
                    "stale-finish",
                    "release",
                    "fresh-start",
                    "fresh-presented"
                ),
                events
            )
            assertEquals("fresh", buffers[0])
            assertEquals("visible", buffers[1])
            assertEquals(1, auraBuffers.nextCandidateIndex())
        }

    @Test
    fun adjacentReleaseRequestsCoalesceButWorkPreservesRequestOrder() {
        val dispatcher = QueuedDispatcher()
        val events = mutableListOf<String>()
        val operations = BlurOperationDispatcher(dispatcher) { events += "release" }

        operations.requestRelease()
        operations.requestRelease()
        operations.submit(onFailure = { throw it }) { events += "work" }
        operations.requestRelease()

        dispatcher.runAll()

        assertEquals(listOf("release", "work", "release"), events)
    }

    @Test
    fun operationFailureIsReportedAndDoesNotWedgeTheQueue() {
        val dispatcher = QueuedDispatcher()
        val events = mutableListOf<String>()
        val failure = AssertionError("fatal")
        val operations = BlurOperationDispatcher(dispatcher) { events += "release" }

        operations.submit(onFailure = { events += requireNotNull(it.message) }) {
            throw failure
        }
        operations.submit(onFailure = { throw it }) { events += "next" }

        dispatcher.runAll()

        assertEquals(listOf("fatal", "next"), events)
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()

        val queuedCount: Int
            get() = tasks.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks.addLast(block)
        }

        fun runNext() {
            tasks.removeFirst().run()
        }

        fun runAll() {
            while (tasks.isNotEmpty()) runNext()
        }
    }
}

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
    fun cancelledQueuedWorkDoesNotMutateAndFreshWorkWaitsForRunningWork() = runBlocking {
        val dispatcher = QueuedDispatcher()
        val events = mutableListOf<String>()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val operations = BlurOperationDispatcher(dispatcher)

        val stale = operations.submit(onFailure = { throw it }) {
            events += "stale-start"
            withContext(NonCancellable) {
                started.complete(Unit)
                finish.await()
                events += "stale-finish"
            }
            ensureActive()
            events += "stale-presented"
        }
        dispatcher.runNext()
        started.await()

        stale.cancel()
        operations.submit(onFailure = { throw it }) { events += "obsolete-mutation" }.cancel()
        operations.submit(onFailure = { throw it }) { events += "fresh" }

        finish.complete(Unit)
        dispatcher.runAll()
        assertEquals(listOf("stale-start", "stale-finish", "fresh"), events)
    }

    @Test
    fun operationFailureIsReportedAndDoesNotWedgeTheQueue() {
        val dispatcher = QueuedDispatcher()
        val events = mutableListOf<String>()
        val failure = AssertionError("fatal")
        val operations = BlurOperationDispatcher(dispatcher)

        operations.submit(onFailure = { events += requireNotNull(it.message) }) {
            throw failure
        }
        operations.submit(onFailure = { throw it }) { events += "next" }

        dispatcher.runAll()

        assertEquals(listOf("fatal", "next"), events)
    }

    @Test
    fun suspendingRecoveryCompletesBeforeTheNextOperationStarts() = runBlocking {
        val dispatcher = QueuedDispatcher()
        val events = mutableListOf<String>()
        val recovered = CompletableDeferred<Unit>()
        val operations = BlurOperationDispatcher(dispatcher)
        operations.submit(onFailure = {
            events += "recovering"
            recovered.await()
            events += "recovered"
        }) { throw OutOfMemoryError("Simulated allocation failure") }
        operations.submit(onFailure = { throw it }) { events += "next" }

        dispatcher.runAll()
        assertEquals(listOf("recovering"), events)
        recovered.complete(Unit)
        dispatcher.runAll()
        assertEquals(listOf("recovering", "recovered", "next"), events)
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

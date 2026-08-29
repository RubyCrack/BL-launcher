package com.ruben.launcherruby.ui.views

import java.util.ArrayDeque
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class BlurOperationHandle internal constructor(
    private val job: CompletableJob
) {
    fun cancel() {
        job.cancel()
    }
}

internal class BlurOperationScope internal constructor(
    private val job: Job
) {
    fun ensureActive() {
        job.ensureActive()
    }
}

/**
 * Process-lifetime FIFO for every operation that can touch BlurUtils global resources.
 *
 * Each operation keeps the queue until its suspend block returns, including any Main-thread
 * publication. Cancelling a queued handle prevents its block from starting; cancelling running
 * synchronous work lets that work finish before the next queued operation or release begins.
 */
internal class BlurOperationDispatcher(
    dispatcher: CoroutineDispatcher,
    private val release: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val stateLock = Any()
    private val queue = ArrayDeque<QueuedOperation>()
    private var workerScheduled = false

    fun submit(
        onFailure: (Throwable) -> Unit,
        operation: suspend BlurOperationScope.() -> Unit
    ): BlurOperationHandle {
        val job = Job()
        enqueue(
            QueuedOperation(
                job = job,
                isRelease = false,
                onFailure = onFailure,
                operation = operation
            )
        )
        return BlurOperationHandle(job)
    }

    fun requestRelease() {
        enqueue(
            operation = QueuedOperation(
                job = Job(),
                isRelease = true,
                onFailure = ::reportReleaseFailure,
                operation = { release() }
            ),
            coalesceAdjacentRelease = true
        )
    }

    private fun enqueue(
        operation: QueuedOperation,
        coalesceAdjacentRelease: Boolean = false
    ) {
        var shouldSchedule = false
        val enqueued = synchronized(stateLock) {
            if (coalesceAdjacentRelease && queue.peekLast()?.isRelease == true) {
                false
            } else {
                queue.addLast(operation)
                if (!workerScheduled) {
                    workerScheduled = true
                    shouldSchedule = true
                }
                true
            }
        }
        if (enqueued && shouldSchedule) scope.launch { drainQueue() }
    }

    private suspend fun drainQueue() {
        while (true) {
            val operation = synchronized(stateLock) {
                if (queue.isEmpty()) {
                    workerScheduled = false
                    null
                } else {
                    queue.removeFirst()
                }
            } ?: return
            runOperation(operation)
        }
    }

    private suspend fun runOperation(operation: QueuedOperation) {
        try {
            withContext(operation.job) {
                operation.operation(BlurOperationScope(operation.job))
            }
        } catch (_: CancellationException) {
            // Cancellation is the queue's pre-start and post-producer freshness barrier.
        } catch (failure: Throwable) {
            runCatching { operation.onFailure(failure) }
                .onFailure(::reportReleaseFailure)
        } finally {
            operation.job.complete()
        }
    }

    private fun reportReleaseFailure(failure: Throwable) {
        scope.launch { throw failure }
    }

    private data class QueuedOperation(
        val job: CompletableJob,
        val isRelease: Boolean,
        val onFailure: (Throwable) -> Unit,
        val operation: suspend BlurOperationScope.() -> Unit
    )
}

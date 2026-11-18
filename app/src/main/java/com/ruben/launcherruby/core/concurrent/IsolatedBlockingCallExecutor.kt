package com.ruben.launcherruby.core.concurrent

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A fixed, isolated budget: stuck Binder calls cannot consume shared dispatcher workers. */
internal class IsolatedBlockingCallExecutor(
    threadName: String,
    threads: Int = 1,
    queueCapacity: Int = 8
) : AutoCloseable {
    private val executor = ThreadPoolExecutor(
        threads,
        threads,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue<Runnable>(queueCapacity.coerceAtLeast(1))
    ) { runnable ->
        Thread(runnable, threadName).apply { isDaemon = true }
    }

    suspend fun <T> run(timeoutMs: Long, onCancellation: () -> Unit = {}, block: () -> T): T? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<T?> { continuation ->
                val future = try {
                    executor.submit {
                        runCatching(block).fold(
                            onSuccess = { value ->
                                if (continuation.isActive) continuation.resume(value)
                            },
                            onFailure = { error ->
                                if (continuation.isActive) continuation.resumeWithException(error)
                            }
                        )
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }
                continuation.invokeOnCancellation {
                    future.cancel(true)
                    executor.purge()
                    onCancellation()
                }
            }
        }

    override fun close() {
        executor.shutdownNow()
    }
}


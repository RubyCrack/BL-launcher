package com.ruben.launcherruby.features.music

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One window per pending burst; an idle source schedules no timer. */
internal class MusicUpdateCoalescer(
    private val waitForWindow: suspend () -> Unit = { delay(100L) }
) {
    private val requests = Channel<Unit>(Channel.CONFLATED)

    fun request() { requests.trySend(Unit) }

    suspend fun collect(publish: () -> Unit) {
        for (request in requests) {
            waitForWindow()
            requests.tryReceive()
            publish()
        }
    }

    private var expiryAtMs: Long? = null
    private var expiryJob: Job? = null

    fun scheduleExpiry(scope: CoroutineScope, deadlineMs: Long?, nowMs: Long) {
        if (deadlineMs == expiryAtMs) return
        expiryJob?.cancel()
        expiryAtMs = deadlineMs
        expiryJob = deadlineMs?.let {
            scope.launch {
                delay((it - nowMs).coerceAtLeast(0L))
                request()
            }
        }
    }

    fun cancelExpiry() {
        expiryJob?.cancel()
        expiryJob = null
        expiryAtMs = null
    }

    fun clear() {
        cancelExpiry()
        requests.tryReceive()
    }
}

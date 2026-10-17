package com.ruben.launcherruby.features.music

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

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

    fun clear() { requests.tryReceive() }
}

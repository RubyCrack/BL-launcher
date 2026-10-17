package com.ruben.launcherruby.features.music

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicUpdateCoalescerTest {
    @Test fun idleSourceSchedulesNoWindowAndBurstPublishesOnlyOnce() = runBlocking {
        val windows = Channel<Unit>(Channel.UNLIMITED)
        var waits = 0
        var publications = 0
        val updates = MusicUpdateCoalescer { waits++; windows.receive() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { updates.collect { publications++ } }
        try {
            repeat(5) { yield() }
            assertEquals(0, waits)
            repeat(100) { updates.request() }
            yield()
            assertEquals(1, waits)
            repeat(100) { updates.request() }
            windows.send(Unit)
            yield()
            assertEquals(1, publications)
            repeat(5) { yield() }
            assertEquals(1, waits)
        } finally { job.cancelAndJoin() }
    }

    @Test fun continuousEventsPublishLatestValueEveryWindowWithoutWaitingForSilence() = runBlocking {
        val windows = Channel<Unit>(Channel.UNLIMITED)
        val updates = MusicUpdateCoalescer { windows.receive() }
        var latest = 0
        val published = mutableListOf<Int>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { updates.collect { published += latest } }
        try {
            repeat(3) { window ->
                updates.request()
                yield()
                repeat(100) { latest++; updates.request() }
                windows.send(Unit)
                yield()
                assertEquals((window + 1) * 100, published.last())
            }
            assertEquals(listOf(100, 200, 300), published)
        } finally { job.cancelAndJoin() }
    }

    @Test fun cancellationAndClearRetirePendingWorkAndAllowRestart() = runBlocking {
        val windows = Channel<Unit>(Channel.UNLIMITED)
        var waits = 0
        var publications = 0
        val updates = MusicUpdateCoalescer { waits++; windows.receive() }
        val old = launch(start = CoroutineStart.UNDISPATCHED) { updates.collect { publications++ } }
        updates.request()
        yield()
        updates.request()
        old.cancelAndJoin()
        updates.clear()
        val fresh = launch(start = CoroutineStart.UNDISPATCHED) { updates.collect { publications++ } }
        try {
            yield()
            assertEquals(1, waits)
            assertEquals(0, publications)
            updates.request()
            yield()
            assertEquals(2, waits)
            windows.send(Unit)
            yield()
            assertEquals(1, publications)
        } finally { fresh.cancelAndJoin() }
    }
}

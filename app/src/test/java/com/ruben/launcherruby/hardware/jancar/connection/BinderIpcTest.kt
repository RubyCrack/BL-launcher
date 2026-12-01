package com.ruben.launcherruby.hardware.jancar.connection

import android.os.IBinder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class BinderIpcTest {
    @Test
    fun blockingPingTimesOutAndCanBeRepeatedAfterItFinishes() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val callCount = AtomicInteger()
        val callerThread = AtomicReference<String>()
        val pingThread = AtomicReference<String>()
        val binder = mockk<IBinder>(relaxed = true)
        every { binder.isBinderAlive } returns true
        every { binder.pingBinder() } answers {
            pingThread.compareAndSet(null, Thread.currentThread().name)
            if (callCount.incrementAndGet() == 1) {
                entered.countDown()
                try {
                    release.await()
                } finally {
                    finished.countDown()
                }
            }
            true
        }

        val first = async(Dispatchers.Default) {
            callerThread.set(Thread.currentThread().name)
            binder.pingBinderBounded(timeoutMs = 100)
        }
        var duplicate: Deferred<Boolean>? = null
        try {
            assertTrue(entered.await(2, SECONDS))
            assertEquals(false, withTimeoutOrNull(1_000) { first.await() })
            assertTrue(pingThread.get().startsWith("OemBinderPing"))
            assertTrue(callerThread.get() != pingThread.get())

            duplicate = async(Dispatchers.Default) { binder.pingBinderBounded(timeoutMs = 1_000) }
            assertEquals(false, withTimeoutOrNull(200) { duplicate.await() })
            assertEquals(1, callCount.get())
        } finally {
            release.countDown()
            withTimeout(2_000) { first.join() }
            duplicate?.let { withTimeout(2_000) { it.join() } }
        }

        assertTrue(finished.await(2, SECONDS))
        assertTrue(binder.pingBinderBounded(timeoutMs = 1_000))
        assertEquals(2, callCount.get())
    }

    @Test
    fun cancellationReturnsPromptlyWhileAnInFlightBinderCallFinishes() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val binder = mockk<IBinder>(relaxed = true)
        every { binder.isBinderAlive } returns true
        every { binder.pingBinder() } answers {
            entered.countDown()
            try {
                release.await()
            } finally {
                finished.countDown()
            }
            true
        }

        val probe = async(Dispatchers.Default) { binder.pingBinderBounded(timeoutMs = 10_000) }
        var duplicate: Deferred<Boolean>? = null
        try {
            assertTrue(entered.await(2, SECONDS))
            probe.cancel()
            assertTrue(withTimeoutOrNull(500) { probe.join(); true } == true)

            duplicate = async(Dispatchers.Default) { binder.pingBinderBounded(timeoutMs = 1_000) }
            assertEquals(false, withTimeoutOrNull(200) { duplicate.await() })
        } finally {
            release.countDown()
            withTimeout(2_000) { probe.join() }
            duplicate?.let { withTimeout(2_000) { it.join() } }
        }

        assertTrue(finished.await(2, SECONDS))
        assertTrue(binder.pingBinderBounded(timeoutMs = 1_000))
    }

    @Test
    fun boundedQueueRejectsOverflowAndCancellationFreesQueuedSlot() = runBlocking {
        val entered = CountDownLatch(6)
        val release = CountDownLatch(1)
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val blockers = List(6) { blockingBinder(entered, release) }
        val queuedCallCounts = List(6) { AtomicInteger() }
        val queued = queuedCallCounts.map { count -> quickBinder(count) }
        val replacementCount = AtomicInteger()
        val replacement = quickBinder(replacementCount)
        val blockerJobs = mutableListOf<Deferred<Boolean>>()
        val queuedJobs = mutableListOf<Deferred<Boolean>>()
        val duplicateJobs = mutableListOf<Deferred<Boolean>>()
        var replacementJob: Deferred<Boolean>? = null
        var overflowJob: Deferred<Boolean>? = null

        try {
            blockers.forEach { binder -> blockerJobs += scope.async { binder.pingBinderBounded(10_000) } }
            assertTrue(entered.await(2, SECONDS))

            queued.forEach { binder ->
                val queuedJob = scope.async { binder.pingBinderBounded(10_000) }
                queuedJobs += queuedJob
                val duplicate = scope.async { binder.pingBinderBounded(1_000) }
                duplicateJobs += duplicate
                assertEquals(false, withTimeoutOrNull(500) { duplicate.await() })
            }

            val overflow = scope.async { quickBinder(AtomicInteger()).pingBinderBounded(1_000) }
            overflowJob = overflow
            assertEquals(false, withTimeoutOrNull(500) { overflow.await() })

            queuedJobs[0].cancelAndJoin()
            assertEquals(0, queuedCallCounts[0].get())

            val replacementProbe = scope.async { replacement.pingBinderBounded(10_000) }
            replacementJob = replacementProbe
            assertNull(withTimeoutOrNull(200) { replacementProbe.await() })

            release.countDown()
            val remainingResults = withTimeout(3_000) {
                (blockerJobs + queuedJobs.drop(1) + replacementProbe).awaitAll()
            }
            assertTrue(remainingResults.all { it })
            assertEquals(false, overflow.await())
            assertEquals(0, queuedCallCounts[0].get())
        } finally {
            release.countDown()
            scope.cancel()
            withTimeout(3_000) {
                (blockerJobs + queuedJobs + duplicateJobs + listOfNotNull(replacementJob, overflowJob)).joinAll()
            }
            dispatcher.close()
        }
    }

    private fun blockingBinder(entered: CountDownLatch, release: CountDownLatch): IBinder =
        mockk<IBinder>(relaxed = true).also { binder ->
            every { binder.isBinderAlive } returns true
            every { binder.pingBinder() } answers {
                entered.countDown()
                release.await()
                true
            }
        }

    private fun quickBinder(callCount: AtomicInteger): IBinder =
        mockk<IBinder>(relaxed = true).also { binder ->
            every { binder.isBinderAlive } returns true
            every { binder.pingBinder() } answers {
                callCount.incrementAndGet()
                true
            }
        }
}

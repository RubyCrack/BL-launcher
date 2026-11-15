package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class WeatherBlockingCallExecutorTest {
    @Test fun nonCooperativeWorkerDoesNotRetainTimedOutRequests() = runTest {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val exited = CountDownLatch(1)
        val executor = IsolatedBlockingCallExecutor("WeatherNonCooperativeTest")
        try {
            val blocked = async(Dispatchers.Default) {
                executor.run(500L) {
                    entered.countDown()
                    try {
                        while (release.count > 0) {
                            try { release.await() } catch (_: InterruptedException) { }
                        }
                        "late"
                    } finally { exited.countDown() }
                }
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertNull(blocked.await())
            // Inspect the real queue; a canceled Future must not wait behind stuck Binder.
            val poolField = IsolatedBlockingCallExecutor::class.java.getDeclaredField("executor")
                .apply { isAccessible = true }
            repeat(3) {
                assertNull(executor.run(30L) { error("Canceled queued work must not execute") })
                assertEquals(0, (poolField.get(executor) as ThreadPoolExecutor).queue.size)
            }
        } finally {
            release.countDown()
            executor.close()
            assertTrue(exited.await(2, TimeUnit.SECONDS))
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun timeoutReturnsWithoutWaitingForBlockingCallToFinish() = runTest {
        val executor = IsolatedBlockingCallExecutor("WeatherBlockingTest")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val exited = CountDownLatch(1)
        try {
            val startedAt = System.nanoTime()
            val pending = async {
                executor.run(timeoutMs = 50L) {
                    entered.countDown()
                    try {
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                        while (release.count > 0 && System.nanoTime() < deadline) {
                            try {
                                release.await(50L, TimeUnit.MILLISECONDS)
                            } catch (_: InterruptedException) {
                            }
                        }
                        "late"
                    } finally {
                        exited.countDown()
                    }
                }
            }
            runCurrent()
            assertTrue(entered.await(2, TimeUnit.SECONDS))

            advanceTimeBy(50L)
            runCurrent()
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L

            assertNull(pending.await())
            assertEquals(1L, exited.count)
            assertTrue("elapsed=$elapsedMs", elapsedMs < 500L)
        } finally {
            release.countDown()
            executor.close()
            assertTrue(exited.await(2, TimeUnit.SECONDS))
        }
    }
}

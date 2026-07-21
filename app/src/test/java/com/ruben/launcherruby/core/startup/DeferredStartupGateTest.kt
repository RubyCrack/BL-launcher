package com.ruben.launcherruby.core.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DeferredStartupGateTest {

    @Test
    fun releasesDeferredWorkOnlyOnce() {
        val gate = DeferredStartupGate()

        assertTrue(gate.tryRelease())
        assertFalse(gate.tryRelease())
    }

    @Test
    fun concurrentCallersReleaseDeferredWorkExactlyOnce() {
        val gate = DeferredStartupGate()
        val start = CountDownLatch(1)
        val finished = CountDownLatch(16)
        val releases = AtomicInteger(0)
        val executor = Executors.newFixedThreadPool(16)

        try {
            repeat(16) {
                executor.execute {
                    start.await()
                    if (gate.tryRelease()) releases.incrementAndGet()
                    finished.countDown()
                }
            }
            start.countDown()

            assertTrue(finished.await(5, TimeUnit.SECONDS))
            assertEquals(1, releases.get())
        } finally {
            executor.shutdownNow()
        }
    }
}

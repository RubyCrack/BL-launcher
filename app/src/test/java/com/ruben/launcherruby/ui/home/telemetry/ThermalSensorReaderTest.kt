package com.ruben.launcherruby.ui.home.telemetry

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ThermalSensorReaderTest {
    @Test fun timedOutWaitersDoNotQueueMoreBlockingReads() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val reader = ThermalSensorReader {
            calls.incrementAndGet()
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            null
        }
        try {
            assertNull(reader.read(50))
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            repeat(3) { assertNull(reader.read(20)) }
            assertEquals(1, calls.get())
        } finally { release.countDown() }
    }
}

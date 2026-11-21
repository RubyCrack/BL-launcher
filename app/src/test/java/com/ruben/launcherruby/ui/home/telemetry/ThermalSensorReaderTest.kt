package com.ruben.launcherruby.ui.home.telemetry

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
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
            assertNull(reader.read(powerRevision = 1, timeoutMs = 50))
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            repeat(3) { assertNull(reader.read(powerRevision = 1, timeoutMs = 20)) }
            assertEquals(1, calls.get())
        } finally { release.countDown() }
    }

    @Test fun unfinishedReadDoesNotSupplyTemperatureForTheNextPowerRevision() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val reader = ThermalSensorReader {
            val temperature = if (calls.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                85
            } else 55
            ThermalZonePolicy.Reading(temperature, "cpu", "thermal_zone0")
        }
        val previousRead = async(start = CoroutineStart.UNDISPATCHED) { reader.read(powerRevision = 1) }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertNull(reader.read(powerRevision = 2, timeoutMs = 50))
            assertEquals(1, calls.get())
        } finally { release.countDown() }
        assertEquals(85, previousRead.await()?.temperatureC)
        assertEquals(55, reader.read(powerRevision = 2)?.temperatureC)
        assertEquals(2, calls.get())
    }
}

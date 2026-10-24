package com.ruben.launcherruby.core.events

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DispatcherProviderTest {
    @Test fun storageSerializesBlockingWork() = assertParallelism("storage", 1)
    @Test fun computationUsesAtMostTwoWorkers() = assertParallelism("computation", 2)
    @Test fun artworkSerializesConversions() = assertParallelism("artwork", 1)
    @Test fun networkUsesAtMostTwoWorkers() = assertParallelism("network", 2)
    @Test fun telemetryUsesAtMostTwoWorkers() = assertParallelism("telemetry", 2)

    @Test fun legacyFieldsAndGettersRemainCompatible() {
        for ((name, expected) in listOf(
            "io" to Dispatchers.IO,
            "default" to Dispatchers.Default,
            "main" to Dispatchers.Main,
            "mainImmediate" to Dispatchers.Main.immediate
        )) {
            assertSame(expected, dispatcher(name))
            val getter = "get" + name.replaceFirstChar { it.uppercase() }
            assertSame(expected, DispatcherProvider::class.java.getMethod(getter).invoke(DispatcherProvider))
        }
    }

    @Test fun slowStorageDoesNotOccupyNetworkOrTelemetryWorkers() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val storage = launch(dispatcher("storage")) {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            for (name in listOf("network", "telemetry", "artwork", "computation")) {
                val available = CountDownLatch(1)
                val task = launch(dispatcher(name)) { available.countDown() }
                assertTrue("$name blocked by storage", available.await(5, TimeUnit.SECONDS))
                task.join()
            }
        } finally {
            release.countDown()
            storage.cancelAndJoin()
        }
    }

    @Test fun cancelledQueuedArtworkNeverRuns() = runBlocking {
        val worker = dispatcher("artwork")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val conversions = AtomicInteger()
        val running = launch(worker) {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val obsolete = List(10) { launch(worker) { conversions.incrementAndGet() } }
            obsolete.forEach { it.cancel() }
            val latest = launch(worker) { conversions.incrementAndGet() }
            release.countDown()
            obsolete.joinAll()
            latest.join()
            assertEquals(1, conversions.get())
        } finally {
            release.countDown()
            running.cancelAndJoin()
        }
    }

    private fun assertParallelism(name: String, limit: Int) = runBlocking {
        val worker = dispatcher(name)
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val started = CountDownLatch(limit)
        val overflow = CountDownLatch(1)
        val release = CountDownLatch(1)
        val tasks = List(20) {
            launch(worker) {
                val count = active.incrementAndGet()
                peak.updateAndGet { maxOf(it, count) }
                if (count > limit) overflow.countDown()
                started.countDown()
                try {
                    check(release.await(5, TimeUnit.SECONDS))
                } finally {
                    active.decrementAndGet()
                }
            }
        }
        try {
            assertTrue("$name did not use its available workers", started.await(5, TimeUnit.SECONDS))
            assertFalse("$name exceeded $limit workers", overflow.await(100, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
            tasks.joinAll()
        }
        assertEquals(limit, peak.get())
    }

    private fun dispatcher(name: String): CoroutineDispatcher =
        DispatcherProvider::class.java.getDeclaredField(name).apply { isAccessible = true }
            .get(DispatcherProvider) as CoroutineDispatcher
}

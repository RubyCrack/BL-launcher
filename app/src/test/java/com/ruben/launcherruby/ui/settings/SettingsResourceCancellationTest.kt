package com.ruben.launcherruby.ui.settings

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SettingsResourceCancellationTest {
    @Test fun samplingKeepsBlockingReadersOffTheCallingThread() = runTest {
        val caller = Thread.currentThread()
        val threads = CopyOnWriteArrayList<Thread>()
        val backend = Backend { threads += Thread.currentThread() }
        val sampler = SettingsResourceSampler(
            reader = SettingsResourceReader { threads += Thread.currentThread(); raw() },
            externalAppMemorySampler = SettingsExternalAppMemorySampler(SettingsExternalAppMemoryReader(backend))
        )
        assertEquals(3, sampler.sample(null).externalApps.apps.size)
        assertTrue(threads.isNotEmpty())
        assertFalse("Blocking resource reads must not run on the caller", threads.any { it === caller })
    }

    @Test fun cancellationDuringRawSamplingDoesNotBeginExternalQueries() = runTest {
        val calls = CopyOnWriteArrayList<String>()
        lateinit var job: Deferred<SettingsResourceSnapshot>
        val sampler = SettingsResourceSampler(
            reader = SettingsResourceReader { calls += "raw"; job.cancel(); raw() },
            externalAppMemorySampler = SettingsExternalAppMemorySampler(SettingsExternalAppMemoryReader(Backend { calls += it }))
        )
        job = async(start = CoroutineStart.LAZY) { sampler.sample(null) }
        job.start()
        try { job.await(); fail("Cancelled sampler returned") } catch (_: CancellationException) { }
        assertEquals(listOf("raw"), calls)
    }

    @Test fun cancellationDuringExternalQueriesStopsBeforeTheNextQuery() = runTest {
        val operations = listOf("processes", "pss", "label:app.1", "label:app.2", "label:app.3")
        for (cancelAt in operations) {
            val calls = mutableListOf<String>()
            var cancelEnabled = true
            lateinit var job: Deferred<SettingsExternalAppMemorySnapshot>
            val sampler = SettingsExternalAppMemorySampler(SettingsExternalAppMemoryReader(Backend {
                calls += it
                if (cancelEnabled && it == cancelAt) job.cancel()
            }))
            job = async(start = CoroutineStart.LAZY) { sampler.sample(0L) }
            job.start()
            try { job.await(); fail("Cancelled external sampler returned") } catch (_: CancellationException) { }
            assertEquals("Queries after $cancelAt", operations.take(operations.indexOf(cancelAt) + 1), calls)
            calls.clear()
            cancelEnabled = false
            sampler.sample(1L)
            assertEquals("Cancelled samples must not populate the cache", operations, calls)
        }
    }

    @Test fun cancelledCachedReadCannotReturnThePreviousSnapshot() = runTest {
        val calls = mutableListOf<String>()
        val sampler = SettingsExternalAppMemorySampler(SettingsExternalAppMemoryReader(Backend { calls += it }))
        sampler.sample(0L)
        val previousCalls = calls.toList()
        val job = async(start = CoroutineStart.LAZY) {
            currentCoroutineContext().cancel()
            sampler.sample(1L)
            fail("Cancelled cached read returned a snapshot")
        }
        job.start()
        try { job.await() } catch (_: CancellationException) { }
        assertEquals(previousCalls, calls)
    }

    private class Backend(private val onRead: (String) -> Unit) : SettingsExternalAppMemoryBackend {
        override val launcherPackageName = "launcher"
        override fun visibleProcesses(): List<SettingsVisibleProcess> {
            onRead("processes")
            return (1..3).map { SettingsVisibleProcess(it, "app.$it", listOf("app.$it")) }
        }
        override fun readPssKb(pids: List<Int>): List<Long> { onRead("pss"); return listOf(30L, 20L, 10L) }
        override fun loadLabel(packageName: String): String { onRead("label:$packageName"); return packageName }
    }

    private fun raw() = RawSettingsResourceSample(2048L, 1024L, 200L, 50L, 100L, 1000L, 20L)
}

package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SettingsExternalAppMemorySamplerTest {

    @Test
    fun refreshesAtSixSecondsAndReusesTheCacheBetweenReads() = runBlocking {
        val backend = QueueExternalBackend("one", "two")
        val reader = SettingsExternalAppMemoryReader(backend)
        val sampler = SettingsExternalAppMemorySampler(reader)

        assertEquals("one", sampler.sample(1_000L).apps.single().packageName)
        assertEquals("one", sampler.sample(6_999L).apps.single().packageName)
        assertEquals("two", sampler.sample(7_000L).apps.single().packageName)
        assertEquals(2, backend.readCount)
    }

    @Test
    fun elapsedTimeRollbackForcesARefresh() = runBlocking {
        val backend = QueueExternalBackend("one", "two")
        val reader = SettingsExternalAppMemoryReader(backend)
        val sampler = SettingsExternalAppMemorySampler(reader)

        assertEquals("one", sampler.sample(7_000L).apps.single().packageName)
        assertEquals("two", sampler.sample(6_999L).apps.single().packageName)
        assertEquals(2, backend.readCount)
    }

    @Test
    fun unavailableSnapshotIsCachedForTheRefreshInterval() = runBlocking {
        val backend = UnavailableBackend()
        val reader = SettingsExternalAppMemoryReader(backend)
        val sampler = SettingsExternalAppMemorySampler(reader)

        assertEquals(SettingsExternalAppMemoryStatus.UNAVAILABLE, sampler.sample(1_000L).status)
        assertEquals(SettingsExternalAppMemoryStatus.UNAVAILABLE, sampler.sample(6_999L).status)
        assertEquals(SettingsExternalAppMemoryStatus.UNAVAILABLE, sampler.sample(7_000L).status)
        assertEquals(2, backend.readCount)
    }

    private class QueueExternalBackend(
        vararg packageNames: String
    ) : SettingsExternalAppMemoryBackend {
        private val queue = packageNames.toMutableList()
        private var currentPackageName = ""
        var readCount = 0
            private set

        override val launcherPackageName = "launcher"

        override fun visibleProcesses(): List<SettingsVisibleProcess> {
            readCount += 1
            currentPackageName = queue.removeAt(0)
            return listOf(SettingsVisibleProcess(1, currentPackageName, listOf(currentPackageName)))
        }

        override fun readPssKb(pids: List<Int>) = listOf(1L)

        override fun loadLabel(packageName: String) = packageName
    }

    private class UnavailableBackend : SettingsExternalAppMemoryBackend {
        override val launcherPackageName = "launcher"
        var readCount = 0
            private set

        override fun visibleProcesses(): List<SettingsVisibleProcess>? {
            readCount += 1
            return null
        }

        override fun readPssKb(pids: List<Int>): List<Long>? = null

        override fun loadLabel(packageName: String): String? = null
    }
}

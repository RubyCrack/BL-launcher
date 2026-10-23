package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SettingsExternalAppMemoryReaderTest {

    @Test
    fun readsOneBoundedBatchAndReturnsPartialTopThree() = runBlocking {
        val backend = FakeBackend(
            processes = (1..30).map { SettingsVisibleProcess(it, "app.$it", listOf("app.$it")) },
            pssKb = (1..24).map { it * 1_000L }
        )

        val snapshot = SettingsExternalAppMemoryReader(backend).read()

        assertEquals((1..24).toList(), backend.requestedPids)
        assertEquals(1, backend.pssReadCount)
        assertEquals(SettingsExternalAppMemoryStatus.PARTIAL, snapshot.status)
        assertEquals(listOf("app.24", "app.23", "app.22"), snapshot.apps.map { it.packageName })
    }

    @Test
    fun ignoresTrailingProcessesWhenPssResponseIsShorter() = runBlocking {
        val backend = FakeBackend(
            processes = (1..4).map { SettingsVisibleProcess(it, "app.$it", listOf("app.$it")) },
            pssKb = listOf(20L, 50L)
        )

        val snapshot = SettingsExternalAppMemoryReader(backend).read()

        assertEquals(SettingsExternalAppMemoryStatus.PARTIAL, snapshot.status)
        assertEquals(listOf("app.2", "app.1"), snapshot.apps.map { it.packageName })
        assertEquals(listOf(50L, 20L), snapshot.apps.map { it.pssKb })
    }

    @Test
    fun excludesOwnAndInvalidProcessesBeforeBoundedPssRead() = runBlocking {
        val backend = FakeBackend(
            launcherPackageName = "launcher.app",
            processes = listOf(
                SettingsVisibleProcess(-1, "invalid", listOf("invalid.app")),
                SettingsVisibleProcess(1, "launcher.app", listOf("launcher.app")),
                SettingsVisibleProcess(2, "missing.packages", emptyList()),
                SettingsVisibleProcess(3, "foreign", listOf("foreign.app"))
            ),
            pssKb = listOf(10_000L)
        )

        val snapshot = SettingsExternalAppMemoryReader(backend).read()

        assertEquals(listOf(3), backend.requestedPids)
        assertEquals(listOf("foreign.app"), snapshot.apps.map { it.packageName })
    }

    @Test
    fun loadsLabelsOnlyForRankedPackages() = runBlocking {
        val backend = FakeBackend(
            processes = (1..4).map { SettingsVisibleProcess(it, "app.$it", listOf("app.$it")) },
            pssKb = listOf(10L, 20L, 30L, 40L),
            labelsByPackage = mapOf("app.4" to "Four", "app.3" to "Three", "app.2" to "Two")
        )

        val snapshot = SettingsExternalAppMemoryReader(backend).read()

        assertEquals(listOf("app.4", "app.3", "app.2"), backend.requestedLabels)
        assertEquals(listOf("Four", "Three", "Two"), snapshot.apps.map { it.label })
    }

    @Test
    fun returnsNoVisibleProcessesForEmptyDiscoveryOrZeroSamples() = runBlocking {
        val emptySnapshot = SettingsExternalAppMemoryReader(FakeBackend(processes = emptyList())).read()
        val zeroSnapshot = SettingsExternalAppMemoryReader(
            FakeBackend(
                processes = listOf(SettingsVisibleProcess(1, "app", listOf("app"))),
                pssKb = listOf(0L)
            )
        ).read()

        assertEquals(SettingsExternalAppMemoryStatus.NO_VISIBLE_PROCESSES, emptySnapshot.status)
        assertTrue(emptySnapshot.apps.isEmpty())
        assertEquals(SettingsExternalAppMemoryStatus.NO_VISIBLE_PROCESSES, zeroSnapshot.status)
        assertTrue(zeroSnapshot.apps.isEmpty())
    }

    @Test
    fun returnsUnavailableWhenDiscoveryOrPssReadIsUnavailable() = runBlocking {
        val unavailableDiscovery = SettingsExternalAppMemoryReader(FakeBackend(processes = null)).read()
        val unavailablePss = SettingsExternalAppMemoryReader(
            FakeBackend(
                processes = listOf(SettingsVisibleProcess(1, "app", listOf("app"))),
                pssKb = null
            )
        ).read()

        assertEquals(SettingsExternalAppMemoryStatus.UNAVAILABLE, unavailableDiscovery.status)
        assertEquals(SettingsExternalAppMemoryStatus.UNAVAILABLE, unavailablePss.status)
    }

    private class FakeBackend(
        override val launcherPackageName: String = "launcher.app",
        private val processes: List<SettingsVisibleProcess>? = emptyList(),
        private val pssKb: List<Long>? = emptyList(),
        private val labelsByPackage: Map<String, String> = emptyMap()
    ) : SettingsExternalAppMemoryBackend {
        var requestedPids: List<Int> = emptyList()
        var pssReadCount = 0
        val requestedLabels = mutableListOf<String>()

        override fun visibleProcesses(): List<SettingsVisibleProcess>? = processes

        override fun readPssKb(pids: List<Int>): List<Long>? {
            requestedPids = pids
            pssReadCount += 1
            return pssKb
        }

        override fun loadLabel(packageName: String): String? {
            requestedLabels += packageName
            return labelsByPackage[packageName]
        }
    }
}

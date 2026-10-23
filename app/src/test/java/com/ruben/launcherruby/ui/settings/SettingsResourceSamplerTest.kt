package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.performance.SectionStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SettingsResourceSamplerTest {

    @Test
    fun processStatNameWithSpacesParsesUtimeAndStime() {
        val stat = "123 (BL Launcher Worker) S " + List(10) { "0" }.joinToString(" ") + " 20 5"

        assertEquals(250L, SettingsResourceSampler.parseProcessCpuMs(stat, clockTickMs = 10L))
    }

    @Test
    fun malformedProcessStatIsUnavailable() {
        assertNull(SettingsResourceSampler.parseProcessCpuMs("123 malformed", clockTickMs = 10L))
        assertNull(SettingsResourceSampler.parseProcessCpuMs("123 (name) S 0", clockTickMs = 10L))
    }

    @Test
    fun secondSampleAddsCpuPercentageWithoutLosingMemoryOrFrames() = runBlocking {
        val frameStats = frameStats()
        val reader = QueueResourceReader(
            RawSettingsResourceSample(
                totalRamBytes = 2_048L,
                availableRamBytes = 700L,
                launcherPssKb = 180L,
                javaHeapUsedBytes = 74L,
                javaHeapMaxBytes = 256L,
                elapsedMs = 1_000L,
                processCpuMs = 200L
            ),
            RawSettingsResourceSample(
                totalRamBytes = 2_048L,
                availableRamBytes = 690L,
                launcherPssKb = 182L,
                javaHeapUsedBytes = 75L,
                javaHeapMaxBytes = 256L,
                elapsedMs = 2_000L,
                processCpuMs = 280L
            )
        )
        val sampler = SettingsResourceSampler(reader)

        assertNull(sampler.sample(frameStats).processCpuPercent)
        val second = sampler.sample(frameStats)

        assertEquals(8.0, second.processCpuPercent!!, 0.001)
        assertEquals(182L, second.launcherPssKb)
        assertEquals(frameStats, second.frameStats)
    }

    @Test
    fun unavailableCpuAndNegativeMemoryOnlyClearAffectedFields() = runBlocking {
        val sampler = SettingsResourceSampler(
            QueueResourceReader(
                RawSettingsResourceSample(
                    totalRamBytes = -1L,
                    availableRamBytes = 700L,
                    launcherPssKb = null,
                    javaHeapUsedBytes = 74L,
                    javaHeapMaxBytes = 256L,
                    elapsedMs = 1_000L,
                    processCpuMs = null
                )
            )
        )

        val snapshot = sampler.sample(frameStats())

        assertNull(snapshot.totalRamBytes)
        assertEquals(700L, snapshot.availableRamBytes)
        assertNull(snapshot.processCpuPercent)
        assertEquals(74L, snapshot.javaHeapUsedBytes)
    }

    @Test
    fun externalAppSnapshotIsComposedWithoutChangingResourceSampling() = runBlocking {
        val frameStats = frameStats()
        val externalBackend = ExternalMemoryBackend()
        val sampler = SettingsResourceSampler(
            reader = QueueResourceReader(
                RawSettingsResourceSample(
                    totalRamBytes = 2_048L,
                    availableRamBytes = 700L,
                    launcherPssKb = 180L,
                    javaHeapUsedBytes = 74L,
                    javaHeapMaxBytes = 256L,
                    elapsedMs = 1_000L,
                    processCpuMs = 200L
                ),
                RawSettingsResourceSample(
                    totalRamBytes = 2_048L,
                    availableRamBytes = 690L,
                    launcherPssKb = 182L,
                    javaHeapUsedBytes = 75L,
                    javaHeapMaxBytes = 256L,
                    elapsedMs = 2_000L,
                    processCpuMs = 280L
                )
            ),
            externalAppMemorySampler = SettingsExternalAppMemorySampler(
                SettingsExternalAppMemoryReader(externalBackend)
            )
        )

        assertNull(sampler.sample(frameStats).processCpuPercent)
        val second = sampler.sample(frameStats)

        assertEquals(8.0, second.processCpuPercent!!, 0.001)
        assertEquals(182L, second.launcherPssKb)
        assertEquals(frameStats, second.frameStats)
        assertEquals("external.app", second.externalApps.apps.single().packageName)
        assertEquals(1, externalBackend.readCount)
    }

    private class QueueResourceReader(
        vararg samples: RawSettingsResourceSample
    ) : SettingsResourceReader {
        private val queue = samples.toMutableList()

        override suspend fun read(): RawSettingsResourceSample = queue.removeAt(0)
    }

    private class ExternalMemoryBackend : SettingsExternalAppMemoryBackend {
        override val launcherPackageName = "launcher"
        var readCount = 0
            private set

        override fun visibleProcesses(): List<SettingsVisibleProcess> {
            readCount += 1
            return listOf(SettingsVisibleProcess(1, "external.app", listOf("external.app")))
        }

        override fun readPssKb(pids: List<Int>) = listOf(10L)

        override fun loadLabel(packageName: String) = "External"
    }

    private fun frameStats() = SectionStats(
        section = "settings_resources",
        frameCount = 1L,
        jankFrames = 0L,
        jankPercent = 0.0,
        droppedFrames = 0L,
        p50Ms = 10.0,
        p90Ms = 10.0,
        p99Ms = 10.0,
        worstMs = 10.0,
        avgGpuMs = 2.0
    )
}

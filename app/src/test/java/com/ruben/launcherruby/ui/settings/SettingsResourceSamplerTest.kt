package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.diagnostics.performance.SectionStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun secondSampleAddsCpuPercentageWithoutLosingMemoryOrFrames() {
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
    fun unavailableCpuAndNegativeMemoryOnlyClearAffectedFields() {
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

    private class QueueResourceReader(
        vararg samples: RawSettingsResourceSample
    ) : SettingsResourceReader {
        private val queue = samples.toMutableList()

        override fun read(): RawSettingsResourceSample = queue.removeAt(0)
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

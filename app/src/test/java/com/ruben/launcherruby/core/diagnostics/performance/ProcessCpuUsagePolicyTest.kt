package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProcessCpuUsagePolicyTest {

    @Test
    fun firstSampleWarmsUpAndSecondCalculatesOneCorePercentage() {
        val policy = ProcessCpuUsagePolicy()

        assertNull(policy.sample(elapsedMs = 1_000L, processCpuMs = 200L))
        assertEquals(8.0, policy.sample(elapsedMs = 2_000L, processCpuMs = 280L)!!, 0.001)
    }

    @Test
    fun multicoreUsageIsNotClamped() {
        val policy = ProcessCpuUsagePolicy()

        policy.sample(elapsedMs = 1_000L, processCpuMs = 100L)

        assertEquals(150.0, policy.sample(elapsedMs = 2_000L, processCpuMs = 1_600L)!!, 0.001)
    }

    @Test
    fun zeroWallDeltaReturnsUnavailable() {
        val policy = ProcessCpuUsagePolicy()
        policy.sample(elapsedMs = 1_000L, processCpuMs = 100L)

        assertNull(policy.sample(elapsedMs = 1_000L, processCpuMs = 120L))
    }

    @Test
    fun counterRollbackReturnsUnavailableAndResetsBaseline() {
        val policy = ProcessCpuUsagePolicy()
        policy.sample(elapsedMs = 2_000L, processCpuMs = 500L)

        assertNull(policy.sample(elapsedMs = 3_000L, processCpuMs = 100L))
        assertEquals(10.0, policy.sample(elapsedMs = 4_000L, processCpuMs = 200L)!!, 0.001)
    }

    @Test
    fun negativeCountersAreRejectedWithoutReplacingValidBaseline() {
        val policy = ProcessCpuUsagePolicy()
        policy.sample(elapsedMs = 1_000L, processCpuMs = 100L)

        assertNull(policy.sample(elapsedMs = -1L, processCpuMs = 200L))
        assertEquals(10.0, policy.sample(elapsedMs = 2_000L, processCpuMs = 200L)!!, 0.001)
    }
}

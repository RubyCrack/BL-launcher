package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupMapTraceReportTest {

    @Test
    fun reportAttributesGcAndJankDeltasToActivePhase() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordPhase(StartupMapPhase.MAP_VIEW_CREATE_START, 1_100L)
        trace.recordSample(raw(1_100L, gc = 4L, over33 = 1L, over100 = 0L))
        trace.recordSample(raw(1_350L, gc = 6L, over33 = 3L, over100 = 1L))
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        trace.advanceTime(17_000L)

        val lines = StartupMapTraceReport.lines(trace.snapshot())

        assertTrue(lines.contains("result=allocation_churn"))
        assertTrue(lines.any { it.contains("phaseSummary=map_view_create_start") && it.contains("gcDelta=2") })
        assertTrue(lines.any { it.contains("phaseSummary=map_view_create_start") && it.contains("over100Delta=1") })
    }

    @Test
    fun reportDetectsMonotonicGrowthBeforeAllocationChurn() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordSample(raw(1_000L, java = 1_000L, native = 500L, gc = 1L))
        trace.recordSample(raw(1_250L, java = 1_400L, native = 700L, gc = 2L))
        trace.recordSample(raw(1_500L, java = 1_800L, native = 900L, gc = 3L))
        trace.recordSample(raw(1_750L, java = 2_100L, native = 1_100L, gc = 4L))
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        trace.advanceTime(17_000L)

        assertTrue(StartupMapTraceReport.lines(trace.snapshot()).contains("result=monotonic_growth"))
    }

    @Test
    fun reportDistinguishesTerminalStatesAndMissingMetrics() {
        val unavailable = StartupMapTrace().apply {
            recordPhase(StartupMapPhase.UNAVAILABLE, 500L)
        }
        val failed = StartupMapTrace().apply {
            recordPhase(StartupMapPhase.FAILED, 600L, "SecurityException")
        }
        val incomplete = StartupMapTrace().apply {
            recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
            cancel(1_500L)
        }

        assertTrue(StartupMapTraceReport.lines(unavailable.snapshot()).contains("result=unavailable"))
        assertTrue(StartupMapTraceReport.lines(failed.snapshot()).contains("result=failed"))
        assertTrue(StartupMapTraceReport.lines(incomplete.snapshot()).contains("result=incomplete"))
        assertTrue(StartupMapTraceReport.lines(incomplete.snapshot()).any { it.contains("pssKb=n/a") })
    }

    @Test
    fun reportIsBoundedAndContainsNoThermalSysfsData() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        repeat(200) { index -> trace.recordSample(raw(1_000L + index)) }

        val lines = StartupMapTraceReport.lines(trace.snapshot())

        assertTrue(lines.size <= 160)
        assertFalse(lines.any { it.contains("thermal", ignoreCase = true) })
        assertFalse(lines.any { it.contains("/sys/") })
    }

    private fun raw(
        atMs: Long,
        java: Long = 1_000L,
        native: Long = 500L,
        gc: Long = 0L,
        over33: Long = 0L,
        over100: Long = 0L
    ) = StartupMapRawSample(
        atMs = atMs,
        javaUsedKb = java,
        javaCapacityKb = 4_000L,
        nativeAllocatedKb = native,
        pssKb = null,
        gcCount = gc,
        frameOver33Count = over33,
        frameOver100Count = over100,
        activity = "Home"
    )
}

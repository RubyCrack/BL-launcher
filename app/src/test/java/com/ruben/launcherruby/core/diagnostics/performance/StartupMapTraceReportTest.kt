package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupMapTraceReportTest {

    @Test
    fun reportAttributesGcAndJankDeltasToActivePhase() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordSample(raw(1_000L, java = 900L, native = 450L, pss = 9_800L, gc = 3L))
        trace.recordPhase(StartupMapPhase.INFLATE_END, 1_075L)
        trace.recordPhase(StartupMapPhase.MAP_VIEW_CREATE_START, 1_100L)
        trace.recordSample(raw(1_350L, java = 1_300L, native = 620L, pss = 10_500L, gc = 6L, over33 = 3L, over100 = 1L))
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        trace.recordSample(raw(2_000L, java = 1_300L, native = 620L, pss = 10_500L, gc = 6L, over33 = 3L, over100 = 1L))
        trace.recordSample(raw(3_000L, java = 1_250L, native = 600L, pss = 10_400L, gc = 8L, over33 = 5L, over100 = 2L))
        trace.advanceTime(17_000L)

        val lines = StartupMapTraceReport.lines(trace.snapshot())

        assertTrue(lines.contains("result=allocation_churn"))
        assertTrue(lines.contains("phaseDuration=inflate_start->inflate_end durationMs=75"))
        assertTrue(lines.any { it.contains("phaseSummary=map_view_create_start") && it.contains("gcDelta=3") })
        assertTrue(lines.any { it.contains("phaseSummary=map_view_create_start") && it.contains("over100Delta=1") })
        assertTrue(lines.any { it.contains("phaseSummary=map_view_create_start") && it.contains("javaDeltaKb=400") })
        assertTrue(lines.any { it.contains("phaseSummary=map_view_create_start") && it.contains("nativeDeltaKb=170") })
        assertTrue(lines.any { it.contains("phaseSummary=map_view_create_start") && it.contains("pssDeltaKb=700") })
    }

    @Test
    fun reportDetectsMonotonicGrowthBeforeAllocationChurn() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordSample(raw(1_000L, java = 1_000L, native = 500L, gc = 1L))
        trace.recordSample(raw(1_250L, java = 1_400L, native = 700L, gc = 2L))
        trace.recordSample(raw(1_500L, java = 1_800L, native = 900L, gc = 3L))
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        trace.recordSample(raw(2_000L, java = 1_000L, native = 500L, gc = 4L))
        trace.recordSample(raw(3_000L, java = 1_400L, native = 700L, gc = 5L))
        trace.recordSample(raw(4_000L, java = 1_800L, native = 900L, gc = 6L))
        trace.recordSample(raw(5_000L, java = 2_100L, native = 1_100L, gc = 7L))
        trace.advanceTime(17_000L)

        assertTrue(StartupMapTraceReport.lines(trace.snapshot()).contains("result=monotonic_growth"))
    }

    @Test
    fun stabilizationClassificationIgnoresNormalPreloadChurn() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordSample(raw(1_000L, java = 1_000L, native = 500L, gc = 1L))
        trace.recordSample(raw(1_250L, java = 3_000L, native = 2_500L, gc = 8L))
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        trace.recordSample(raw(2_000L, java = 2_000L, native = 1_500L, gc = 8L))
        trace.recordSample(raw(3_000L, java = 1_950L, native = 1_450L, gc = 8L))
        trace.recordSample(raw(4_000L, java = 1_900L, native = 1_400L, gc = 8L))
        trace.advanceTime(17_000L)

        assertTrue(StartupMapTraceReport.lines(trace.snapshot()).contains("result=stable"))
    }

    @Test
    fun stabilizationUsesFirstPostLoadSampleAsCounterBaseline() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordSample(raw(1_900L, gc = 1L))
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        trace.recordSample(raw(2_100L, gc = 8L))
        trace.recordSample(raw(3_100L, gc = 8L))
        trace.recordSample(raw(4_100L, gc = 8L))
        trace.advanceTime(17_000L)

        assertTrue(StartupMapTraceReport.lines(trace.snapshot()).contains("result=stable"))
    }

    @Test
    fun durationsFollowObservedEventsIncludingTerminalFailure() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordPhase(StartupMapPhase.GET_MAP_ASYNC_START, 1_500L)
        trace.recordPhase(StartupMapPhase.FAILED, 1_700L, "IllegalStateException")

        val lines = StartupMapTraceReport.lines(trace.snapshot())

        assertTrue(lines.contains("phaseDuration=inflate_start->get_map_async_start durationMs=500"))
        assertTrue(lines.contains("phaseDuration=get_map_async_start->failed durationMs=200"))
    }

    @Test
    fun monotonicJavaGrowthDoesNotRequireNativeHeapToAlsoGrow() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        trace.recordSample(raw(2_000L, java = 1_000L, native = 900L))
        trace.recordSample(raw(3_000L, java = 1_500L, native = 920L))
        trace.recordSample(raw(4_000L, java = 2_100L, native = 880L))
        trace.advanceTime(17_000L)

        assertTrue(StartupMapTraceReport.lines(trace.snapshot()).contains("result=monotonic_growth"))
    }

    @Test
    fun javaDropBeforeGrowingTailIsAllocationChurnInsteadOfMonotonicGrowth() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        listOf(1_000L, 10_000L, 1_200L, 2_000L, 2_100L).forEachIndexed { index, java ->
            trace.recordSample(raw(2_000L + index * 1_000L, java = java, gc = index.toLong()))
        }
        trace.advanceTime(17_000L)

        assertTrue(StartupMapTraceReport.lines(trace.snapshot()).contains("result=allocation_churn"))
    }

    @Test
    fun nativeDropBeforeGrowingTailIsNotMonotonicGrowth() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        listOf(1_000L, 10_000L, 1_200L, 2_000L, 2_100L).forEachIndexed { index, native ->
            trace.recordSample(raw(2_000L + index * 1_000L, native = native))
        }
        trace.advanceTime(17_000L)

        assertTrue(StartupMapTraceReport.lines(trace.snapshot()).contains("result=stable"))
    }

    @Test
    fun monotonicNativeGrowthDoesNotRequireJavaHeapToAlsoGrow() {
        val trace = StartupMapTrace()
        trace.recordPhase(StartupMapPhase.INFLATE_START, 1_000L)
        trace.recordPhase(StartupMapPhase.MAP_LOADED, 2_000L)
        trace.recordSample(raw(2_000L, java = 2_500L, native = 500L))
        trace.recordSample(raw(3_000L, java = 1_800L, native = 1_100L))
        trace.recordSample(raw(4_000L, java = 1_000L, native = 1_700L))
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

        assertTrue(lines.contains("reportedSamples=128/128"))
        assertTrue(lines.size <= 160)
        assertFalse(lines.any { it.contains("thermal", ignoreCase = true) })
        assertFalse(lines.any { it.contains("/sys/") })
    }

    private fun raw(
        atMs: Long,
        java: Long = 1_000L,
        native: Long = 500L,
        pss: Long? = null,
        gc: Long = 0L,
        over33: Long = 0L,
        over100: Long = 0L
    ) = StartupMapRawSample(
        atMs = atMs,
        javaUsedKb = java,
        javaCapacityKb = 4_000L,
        nativeAllocatedKb = native,
        pssKb = pss,
        gcCount = gc,
        frameOver33Count = over33,
        frameOver100Count = over100,
        activity = "Home"
    )
}

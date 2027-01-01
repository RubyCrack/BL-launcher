package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceFrameDiagnosticsTest {
    @Test fun slowTailReportsHistogramLimitInsteadOfAnUnqualifiedMidpoint() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        repeat(100) { index ->
            val duration = when (index) {
                98 -> 420_000_000L
                99 -> 700_000_000L
                else -> 10_000_000L
            }
            capture.record("Home", "classic", 0, duration, 0, 0, 0)
        }
        val snapshot = capture.finish()
        val report = PerformanceFrameReport.lines(snapshot, snapshot.counts, 100, 16_666_667L, true)
        assertEquals(420.0, snapshot.total!!.p99Ms, 0.0)
        assertTrue(report.any { it.contains("overflowFromMs=250") && it.contains("lower_bound") })
    }

    @Test fun stageAveragesUseOnlyValidSamplesAcrossSectionsAndIncludeMeasuredZeros() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        capture.record("Home", "classic", 1, 20_000_000, 0, -1, 8_000_000, -1, 2_000_000)
        capture.record("Settings", "settings", 2, 20_000_000, 0, 3_000_000, 1_000_000, 4_000_000, -1)
        capture.record("Settings", "settings", 3, 20_000_000, 0, 0, 0, 0, -1)
        val snapshot = capture.finish()
        val total = snapshot.total!!
        assertEquals(3L, total.frameCount)
        assertEquals(2.0, total.avgLayoutMeasureMs, 0.0)
        assertEquals(2.0, total.avgDrawMs, 0.0)
        assertEquals(2.0, total.avgGpuMs, 0.0)
        assertTrue(snapshot.sections.single { it.section == "Home:classic" }.avgGpuMs.isNaN())
    }

    @Test fun missingStagesAreNotReportedAsZeroOrPartialDurations() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        capture.record("Home", "classic", 1, 20_000_000, 0, 3_000_000, -1, -1, -1)
        val snapshot = capture.finish()
        val report = PerformanceFrameReport.lines(snapshot, snapshot.counts, 100, 16_666_667L, true)
        assertTrue(report.contains("WINDOW_STAGES avgLayout=n/a avgDraw=n/a avgGpuApprox=n/a"))
    }

    @Test fun delayedOldSessionCannotMutateNewSessionTotalsOrSections() {
        val old = PerformanceFrameDiagnostics(16_666_667L)
        old.record("Home", "classic", 10, 20_000_000L, 0, 0, 0)
        val frozen = old.finish()
        val next = PerformanceFrameDiagnostics(16_666_667L)
        old.record("Settings", "settings", 20, 200_000_000L, 2, 0, 0)
        next.record("Settings", "settings", 30, 60_000_000L, 0, 0, 0)
        assertEquals(frozen, old.snapshot())
        val snapshot = next.finish()
        assertEquals(1L, snapshot.counts.total)
        assertEquals(1L, snapshot.counts.over50)
        assertEquals(0L, snapshot.counts.over100)
        assertEquals(snapshot.counts.total, snapshot.total!!.frameCount)
        assertEquals(snapshot.total!!.frameCount, snapshot.sections.sumOf { it.frameCount })
        assertEquals("Settings:settings", snapshot.sections.single().section)
    }

    @Test fun reportUsesFrozenTotalsAndKeepsWindowAndUnavailableStageLabels() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        capture.record("Settings", "settings", 10, 80_000_000L, 3, -1, 0)
        val snapshot = capture.finish()
        val report = PerformanceFrameReport.lines(snapshot, snapshot.counts, 100, 16_666_667L, true).joinToString("\n")
        org.junit.Assert.assertTrue(report.contains("MEASUREMENT_WINDOW durationMs=100 total=1"))
        org.junit.Assert.assertTrue(report.contains("WINDOW_STATS budgetMs=16.67 frames=1"))
        org.junit.Assert.assertTrue(report.contains("section=Settings:settings frames=1"))
        org.junit.Assert.assertTrue(report.contains("commandIssueMs=n/a"))
    }

    @Test fun stoppingFreezesTheExportAndLateCallbacksCannotChangeIt() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        capture.record("Home", "classic", 10L, 20_000_000L, 0, 0L, 0L)
        val exported = capture.finish()
        capture.record("Settings", "settings", 20L, 100_000_000L, 9, 0L, 0L)
        assertEquals(exported, capture.snapshot())
    }

    @Test fun attributesFramesToTheirOwnWindowAndKeepsWorstContext() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        capture.record("Home", "classic", 100L, 40_000_000L, 2, 3_000_000L, 7_000_000L)
        capture.record("Settings", "settings", 250L, 80_000_000L, 1, 5_000_000L, 9_000_000L)
        capture.record("Home", "classic", 300L, 20_000_000L, 0, 1_000_000L, 3_000_000L)

        val snapshot = capture.snapshot()
        assertEquals(3L, snapshot.callbackReportsDropped)
        assertEquals(2L, snapshot.sections.single { it.section == "Home:classic" }.frameCount)
        assertEquals(1L, snapshot.sections.single { it.section == "Settings:settings" }.frameCount)
        assertEquals("Settings", snapshot.worst!!.activity)
        assertEquals("settings", snapshot.worst!!.section)
        assertEquals(250L, snapshot.worst!!.observedAtMs)
        assertEquals(80_000_000L, snapshot.worst!!.durationNanos)
        assertEquals(3.0, snapshot.avgCommandIssueMs, 0.0001)
        assertEquals(19.0 / 3, snapshot.avgSwapBuffersMs, 0.0001)
    }

    @Test fun countsMissingCallbacksWithoutInventingMeasuredFrames() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        capture.record("Home", "dashboard", 20L, -1L, 7, -1L, -1L)
        val snapshot = capture.snapshot()
        assertEquals(7L, snapshot.callbackReportsDropped)
        assertEquals(0, snapshot.sections.size)
        assertNull(snapshot.worst)
        assertNull(snapshot.total)
    }

    @Test fun sessionTotalMatchesOneHistogramAcrossUnevenSections() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        val expected = FrameStatsAccumulator(16_666_667L)
        listOf(10L, 15L, 16L, 19L, 35L, 400L).forEachIndexed { index, ms ->
            val activity = if (index < 5) "Home" else "Settings"
            val cost = index * 1_000_000L
            capture.record(activity, "classic", index.toLong(), ms * 1_000_000L, 0, cost, 0, cost, cost)
            expected.record("measurement", ms * 1_000_000L, cost, cost, cost)
        }
        assertEquals(expected.sectionStats("measurement"), capture.finish().total)
    }

    @Test fun unavailableStageIsExcludedFromItsAverageAndSessionsAreIndependent() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        capture.record("Home", "performance", 10L, 30_000_000L, -1, -1L, 8_000_000L)
        capture.record("Home", "performance", 20L, 50_000_000L, 0, 4_000_000L, -1L)
        val snapshot = capture.snapshot()
        assertEquals(4.0, snapshot.avgCommandIssueMs, 0.0)
        assertEquals(8.0, snapshot.avgSwapBuffersMs, 0.0)
        assertEquals(0L, snapshot.callbackReportsDropped)
        assertEquals(0, PerformanceFrameDiagnostics(16_666_667L).snapshot().sections.size)
    }

    @Test fun freeformCardSectionIsAttributedSeparatelyFromDefaultDashboard() {
        val capture = PerformanceFrameDiagnostics(16_666_667L)
        capture.record("Home", "dashboard", 10L, 12_000_000L, 0, 1_000_000L, 1_000_000L)
        capture.record("Home", "dashboard_freeform", 20L, 20_000_000L, 0, 2_000_000L, 2_000_000L)
        val snapshot = capture.snapshot()
        assertEquals(1L, snapshot.sections.single { it.section == "Home:dashboard" }.frameCount)
        assertEquals(1L, snapshot.sections.single { it.section == "Home:dashboard_freeform" }.frameCount)
    }
}

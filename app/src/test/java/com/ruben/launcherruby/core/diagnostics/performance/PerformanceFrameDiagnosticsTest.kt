package com.ruben.launcherruby.core.diagnostics.performance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PerformanceFrameDiagnosticsTest {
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
}

package com.ruben.launcherruby.core.diagnostics.performance

import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticGraphicsSnapshot
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkSnapshot
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceRuntimeReportTest {
    @Test fun fullSummaryKeepsEarlyPeakAndPreviewKeepsDiagnosticFields() {
        val summary = PerformanceRuntimeReport.Summary()
        val early = sample(0, 900, 100, 30)
        val late = sample(5_000, 300, 20, 31)
        summary.add(early)
        summary.add(late)
        assertTrue(summary.reportLine()!!.contains("nativePeakKb=900"))
        val report = StringBuilder()
        PerformanceRuntimeReport.appendRetainedPreview(report, listOf(early, late), 1, 0, 5_000L)
        val text = report.toString()
        assertTrue(text.contains("pssDeltaKb="))
        assertTrue(text.contains("gc="))
        assertTrue(text.contains("thermalLevels="))
        assertTrue(text.contains("thermal=30..31C"))
        assertTrue(text.contains("t(ms) javaU"))
        assertTrue(text.contains("RUNTIME CONTEXT / THERMAL WATCHDOG"))
    }

    private fun sample(elapsed: Long, native: Long, pss: Long, temperature: Int) = PerformanceRuntimeReport.Sample(
        elapsed, 100, 200, native, pss, 2, elapsed / 10, "Home", "n/a/${temperature}C", "NONE",
        "off", "home", false, null, null, PerformanceRuntimeReport.Sensors(null, null, "none"),
        DiagnosticGraphicsSnapshot("configured=x", "applied=x", "runtime=x"),
        MapWorkSnapshot(1, true, true, true, true, false, false, elapsed, List(10) { 0L }), "PERF_CPU none"
    )
}

package com.ruben.launcherruby.core.diagnostics.performance

import java.util.Locale

internal object PerformanceFrameReport {
    fun lines(
        snapshot: PerformanceFrameDiagnostics.Snapshot,
        lifetime: PerformanceFrameDiagnostics.Counts,
        durationMs: Long,
        frameBudgetNanos: Long,
        available: Boolean
    ): List<String> = buildString {
        appendLine(); appendLine("=== FRAMES ===")
        if (!available) { appendLine("FrameMetrics unavailable (API < 24)"); return@buildString }
        appendLine("SINCE_PROCESS_START total=${lifetime.total} >16.7=${lifetime.over16} >33.3=${lifetime.over33} " +
            ">50=${lifetime.over50} >100=${lifetime.over100} worst=${ms(lifetime.worstNanos)}")
        appendLine("MEASUREMENT_WINDOW durationMs=${durationMs} total=${snapshot.counts.total} >16.7=${snapshot.counts.over16} " +
            ">33.3=${snapshot.counts.over33} >50=${snapshot.counts.over50} >100=${snapshot.counts.over100} worst=${ms(snapshot.counts.worstNanos)}")
        val stats = snapshot.total
        if (stats == null) {
            appendLine("WINDOW_STATS none")
        } else {
            appendLine("WINDOW_STATS budgetMs=${format(frameBudgetNanos / 1_000_000.0)} " +
                "frames=${stats.frameCount} jank=${stats.jankFrames} (${format(stats.jankPercent)}%) " +
                "dropped=${stats.droppedFrames}")
            appendLine("WINDOW_PERCENTILES p50=${format(stats.p50Ms)}ms p90=${format(stats.p90Ms)}ms " +
                "p99=${format(stats.p99Ms)}ms worst=${format(stats.worstMs)}ms")
            appendLine("WINDOW_STAGES avgLayout=${format(stats.avgLayoutMeasureMs)}ms " +
                "avgDraw=${format(stats.avgDrawMs)}ms avgGpuApprox=${format(stats.avgGpuMs)}ms")
        }
        val diagnostic = snapshot
        appendLine("FRAME_CALLBACK_REPORTS_DROPPED count=${diagnostic.callbackReportsDropped} " +
            "note=missing_metric_reports_not_display_frames")
        appendLine("RENDER_STAGES avgCommandIssueMs=${format(diagnostic.avgCommandIssueMs)} " +
            "avgSwapBuffersMs=${format(diagnostic.avgSwapBuffersMs)} note=not_direct_gpu_execution_time")
        diagnostic.worst?.let { worst ->
            appendLine("WORST_FRAME observedAtMs=${worst.observedAtMs} " +
                "activity=${worst.activity} section=${worst.section} " +
                "durationMs=${format(worst.durationNanos / 1_000_000.0)} " +
                "commandIssueMs=${measuredStageMs(worst.commandIssueNanos)} " +
                "swapBuffersMs=${measuredStageMs(worst.swapBuffersNanos)} " +
                "timestamp=callback_receipt_relative_to_session")
        }
        appendLine("dropped in WINDOW_STATS = estimated exceeded frame budgets, not observed compositor drops")
        appendLine("=== FRAMES BY WINDOW / HOME SECTION ===")
        diagnostic.sections.forEach { section ->
            appendLine("section=${section.section} frames=${section.frameCount} " +
                "jankPct=${format(section.jankPercent)} p50Ms=${format(section.p50Ms)} " +
                "p90Ms=${format(section.p90Ms)} p99Ms=${format(section.p99Ms)} " +
                "worstMs=${format(section.worstMs)}")
        }
    }.lines()

    private fun ms(nanos: Long) = "%.1fms".format(nanos / 1_000_000.0)
    private fun format(value: Double): String =
        if (value.isFinite()) String.format(Locale.US, "%.2f", value) else "n/a"
    private fun measuredStageMs(nanos: Long): String =
        if (nanos < 0L) "n/a" else format(nanos / 1_000_000.0)
}

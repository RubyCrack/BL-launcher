package com.ruben.launcherruby.core.diagnostics.performance

/** Session-local, bounded aggregates; no disk access or per-frame history. */
internal class PerformanceFrameDiagnostics(
    frameBudgetNanos: Long,
    val startedAtNanos: Long = 0L
) {
    data class WorstFrame(
        val activity: String,
        val section: String,
        val observedAtMs: Long,
        val durationNanos: Long,
        val commandIssueNanos: Long,
        val swapBuffersNanos: Long
    )

    data class Snapshot(
        val sections: List<SectionStats>,
        val callbackReportsDropped: Long,
        val worst: WorstFrame?,
        val avgCommandIssueMs: Double,
        val avgSwapBuffersMs: Double,
        val counts: Counts,
        val total: SectionStats?
    )

    data class Counts(
        val total: Long = 0L, val over16: Long = 0L, val over33: Long = 0L,
        val over50: Long = 0L, val over100: Long = 0L, val worstNanos: Long = 0L
    ) {
        operator fun plus(other: Counts) = Counts(
            total + other.total, over16 + other.over16, over33 + other.over33,
            over50 + other.over50, over100 + other.over100, maxOf(worstNanos, other.worstNanos)
        )
    }

    private val accumulator = FrameStatsAccumulator(frameBudgetNanos)
    private val totalAccumulator = FrameStatsAccumulator(frameBudgetNanos)
    private var totalFrames = 0L
    private var over16 = 0L
    private var over33 = 0L
    private var over50 = 0L
    private var over100 = 0L
    private var callbackReportsDropped = 0L
    private var worstActivity = ""
    private var worstSection = ""
    private var worstObservedAtMs = 0L
    private var worstDurationNanos = -1L
    private var worstCommandIssueNanos = -1L
    private var worstSwapBuffersNanos = -1L
    private var commandSum = 0L
    private var commandCount = 0L
    private var swapSum = 0L
    private var swapCount = 0L
    private var accepting = true

    @Synchronized
    fun record(
        activity: String,
        section: String,
        observedAtMs: Long,
        durationNanos: Long,
        droppedReports: Int,
        commandIssueNanos: Long,
        swapBuffersNanos: Long,
        layoutMeasureNanos: Long = 0L,
        drawNanos: Long = 0L
    ) {
        if (!accepting) return
        callbackReportsDropped += droppedReports.coerceAtLeast(0)
        if (durationNanos < 0L) return
        totalFrames++
        if (durationNanos > 16_700_000L) over16++
        if (durationNanos > 33_300_000L) over33++
        if (durationNanos > 50_000_000L) over50++
        if (durationNanos > 100_000_000L) over100++
        // The caller supplies only the fixed Home sections / Settings / other.
        val key = when (activity) {
            "Home" -> when (section) {
                "dashboard" -> "Home:dashboard"
                "dashboard_freeform" -> "Home:dashboard_freeform"
                "classic" -> "Home:classic"
                "performance" -> "Home:performance"
                "phone_card" -> "Home:phone_card"
                else -> "Home:unknown"
            }
            "Settings" -> "Settings:settings"
            else -> "Other:other"
        }
        accumulator.record(
            key, durationNanos, layoutMeasureNanos, drawNanos,
            commandIssueNanos.coerceAtLeast(0L) + swapBuffersNanos.coerceAtLeast(0L)
        )
        totalAccumulator.record(
            "measurement", durationNanos, layoutMeasureNanos, drawNanos,
            commandIssueNanos.coerceAtLeast(0L) + swapBuffersNanos.coerceAtLeast(0L)
        )
        if (durationNanos > worstDurationNanos) {
            worstActivity = activity
            worstSection = section
            worstObservedAtMs = observedAtMs
            worstDurationNanos = durationNanos
            worstCommandIssueNanos = commandIssueNanos
            worstSwapBuffersNanos = swapBuffersNanos
        }
        if (commandIssueNanos >= 0L) { commandSum += commandIssueNanos; commandCount++ }
        if (swapBuffersNanos >= 0L) { swapSum += swapBuffersNanos; swapCount++ }
    }

    @Synchronized
    fun finish(): Snapshot {
        accepting = false
        return snapshot()
    }

    @Synchronized
    fun counts(): Counts = Counts(
        totalFrames, over16, over33, over50, over100, worstDurationNanos.coerceAtLeast(0L)
    )

    @Synchronized
    fun snapshot(): Snapshot = Snapshot(
        accumulator.snapshot(), callbackReportsDropped,
        if (worstDurationNanos < 0L) null else WorstFrame(
            worstActivity, worstSection, worstObservedAtMs, worstDurationNanos,
            worstCommandIssueNanos, worstSwapBuffersNanos
        ),
        if (commandCount == 0L) Double.NaN else commandSum / commandCount / 1_000_000.0,
        if (swapCount == 0L) Double.NaN else swapSum / swapCount / 1_000_000.0,
        counts(), totalAccumulator.sectionStats("measurement")
    )
}

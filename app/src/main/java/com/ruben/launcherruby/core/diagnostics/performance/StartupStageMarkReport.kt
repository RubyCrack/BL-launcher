package com.ruben.launcherruby.core.diagnostics.performance

import java.util.Locale

internal data class StartupStageMark(
    val name: String,
    val nanos: Long,
    val frameOver16: Long,
    val frameOver33: Long
)

internal data class StartupFrameSummary(
    val total: Long,
    val over16: Long,
    val over33: Long,
    val over100: Long,
    val worstNanos: Long
)

internal object StartupStageMarkReport {
    private val prefixes = listOf("Home.startup.", "App.deferredClient.", "App.deferredClients.")

    fun lines(originNanos: Long?, marks: List<StartupStageMark>): List<String> {
        val filtered = marks.filter { mark -> prefixes.any(mark.name::startsWith) }
        var previous: StartupStageMark? = null
        return filtered.map { mark ->
            val elapsedMs = originNanos?.let {
                (mark.nanos - it).coerceAtLeast(0L) / 1_000_000.0
            }
            val over16 = previous?.let { mark.frameOver16 - it.frameOver16 } ?: 0L
            val over33 = previous?.let { mark.frameOver33 - it.frameOver33 } ?: 0L
            previous = mark
            "name=${mark.name} " +
                "elapsedMs=${elapsedMs?.let { String.format(Locale.US, "%.1f", it) } ?: "n/a"} " +
                "framesOver16Delta=$over16 framesOver33Delta=$over33"
        }
    }
}

internal object StartupFrameSummaryReport {
    fun lines(summary: StartupFrameSummary): List<String> = listOf(
        "total=${summary.total} over16=${summary.over16} over33=${summary.over33} " +
            "over100=${summary.over100} " +
            "worstMs=${String.format(Locale.US, "%.1f", summary.worstNanos / 1_000_000.0)}"
    )
}

internal object StartupFrameCapturePolicy {
    fun shouldStop(postFrameReady: Boolean, deferredClientsSettled: Boolean): Boolean =
        postFrameReady && deferredClientsSettled
}

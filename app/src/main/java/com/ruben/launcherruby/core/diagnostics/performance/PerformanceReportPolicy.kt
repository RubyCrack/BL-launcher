package com.ruben.launcherruby.core.diagnostics.performance

internal object PerformanceReportPolicy {
    fun effectiveRefreshRate(refreshRateHz: Float?): Float =
        refreshRateHz?.takeIf { it in 20f..240f } ?: DEFAULT_REFRESH_RATE_HZ

    fun frameBudgetNanos(refreshRateHz: Float): Long =
        Math.round(1_000_000_000.0 / effectiveRefreshRate(refreshRateHz))

    fun isTooShort(durationMs: Long): Boolean = durationMs < MIN_USEFUL_SESSION_MS

    fun exportFeedback(saved: Boolean, status: String, durationMs: Long): String {
        val result = if (saved) "Performance guardado" else "Performance no guardado"
        val warning = if (isTooShort(durationMs)) "; captura corta: graba al menos 60 s" else ""
        return "$result (${durationMs / 1000L} s): $status$warning"
    }

    fun shouldCaptureFrame(
        perfActive: Boolean,
        fpsActive: Boolean,
        startupMapActive: Boolean,
        startupStageActive: Boolean = false,
        settingsResourceActive: Boolean = false
    ): Boolean = perfActive || fpsActive || startupMapActive || startupStageActive || settingsResourceActive

    private const val DEFAULT_REFRESH_RATE_HZ = 60f
    private const val MIN_USEFUL_SESSION_MS = 60_000L
}

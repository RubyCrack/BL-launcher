package com.ruben.launcherruby.core.diagnostics.performance

internal class SettingsFrameLoadMonitor {
    private val lock = Any()
    private var accumulator = FrameStatsAccumulator()

    @Volatile
    var isActive: Boolean = false
        private set

    fun start(frameBudgetNanos: Long) = synchronized(lock) {
        accumulator = FrameStatsAccumulator(frameBudgetNanos)
        isActive = true
    }

    fun stop() {
        isActive = false
    }

    fun record(frameDurationNanos: Long, gpuApproxNanos: Long) {
        if (!isActive) return
        synchronized(lock) {
            if (isActive) {
                accumulator.record(
                    section = SECTION,
                    frameDurationNanos = frameDurationNanos,
                    gpuNanos = gpuApproxNanos
                )
            }
        }
    }

    fun snapshot(): SectionStats? = synchronized(lock) {
        accumulator.sectionStats(SECTION)
    }

    private companion object {
        private const val SECTION = "settings_resources"
    }
}

package com.ruben.launcherruby.core.diagnostics.performance

internal class SettingsFrameLoadMonitor {
    private val lock = Any()
    private var accumulator = FrameStatsAccumulator()
    private var currentSession = 0L

    @Volatile
    var isActive: Boolean = false
        private set

    fun start(frameBudgetNanos: Long): Long = synchronized(lock) {
        currentSession++
        accumulator = FrameStatsAccumulator(frameBudgetNanos)
        isActive = true
        currentSession
    }

    fun stop(session: Long) = synchronized(lock) {
        if (session == currentSession) isActive = false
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

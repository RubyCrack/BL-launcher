package com.ruben.launcherruby.core.diagnostics.performance

internal class SettingsFrameLoadMonitor {
    private val lock = Any()
    private var accumulator = FrameStatsAccumulator()
    private var currentSession = 0L

    @Volatile
    var activeSession: Long = 0L
        private set
    val isActive: Boolean get() = activeSession != 0L

    fun start(frameBudgetNanos: Long): Long = synchronized(lock) {
        currentSession++
        accumulator = FrameStatsAccumulator(frameBudgetNanos)
        activeSession = currentSession
        currentSession
    }

    fun stop(session: Long) = synchronized(lock) {
        if (session == currentSession) activeSession = 0L
    }

    fun record(frameDurationNanos: Long, gpuApproxNanos: Long, session: Long = activeSession) {
        if (session == 0L) return
        synchronized(lock) {
            if (session == activeSession) {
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

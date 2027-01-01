package com.ruben.launcherruby.core.diagnostics.performance

internal data class StartupFrameCaptureSnapshot(
    val active: Boolean,
    val summary: StartupFrameSummary
) {
    val markFrameOver16: Long = summary.over16
    val markFrameOver33: Long = summary.over33
}

internal class StartupFrameCaptureState(initiallyActive: Boolean = true) {
    private val lock = Any()
    @Volatile var active = initiallyActive
        private set
    private var stopRequested = false
    private var total = 0L
    private var over16 = 0L
    private var over33 = 0L
    private var over100 = 0L
    private var worstNanos = 0L

    fun start() = synchronized(lock) { active = true }

    fun expire() = synchronized(lock) { active = false }

    fun requestStop() {
        synchronized(lock) {
            if (active) stopRequested = true
        }
    }

    fun recordFrame(isHomeFrame: Boolean, frameNanos: () -> Long): Long? {
        if (!isHomeFrame || !active) return null
        return synchronized(lock) {
            if (!active) return@synchronized null

            val nanos = frameNanos()
            if (nanos < 0L) return@synchronized null
            total++
            if (nanos > FRAME_16_NANOS) over16++
            if (nanos > FRAME_33_NANOS) over33++
            if (nanos > FRAME_100_NANOS) over100++
            if (nanos > worstNanos) worstNanos = nanos
            if (stopRequested) active = false
            nanos
        }
    }

    fun snapshot(): StartupFrameCaptureSnapshot =
        synchronized(lock) {
            StartupFrameCaptureSnapshot(
                active = active,
                summary = StartupFrameSummary(
                    total = total,
                    over16 = over16,
                    over33 = over33,
                    over100 = over100,
                    worstNanos = worstNanos
                )
            )
        }

    private companion object {
        const val FRAME_16_NANOS = 16_700_000L
        const val FRAME_33_NANOS = 33_300_000L
        const val FRAME_100_NANOS = 100_000_000L
    }
}

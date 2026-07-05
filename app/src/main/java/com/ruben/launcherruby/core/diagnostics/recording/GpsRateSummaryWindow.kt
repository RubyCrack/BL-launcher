package com.ruben.launcherruby.core.diagnostics.recording

internal class GpsRateSummaryWindow(private val windowMs: Long) {
    data class Summary(
        val samples: Int,
        val callbackMinMs: Long,
        val callbackAverageMs: Long,
        val callbackMaxMs: Long,
        val fixMinMs: Long,
        val fixAverageMs: Long,
        val fixMaxMs: Long
    )

    private data class Accumulator(
        var count: Int = 0,
        var sum: Long = 0L,
        var min: Long = Long.MAX_VALUE,
        var max: Long = Long.MIN_VALUE
    ) {
        fun add(value: Long) {
            if (value <= 0L) return
            count++
            sum += value
            min = minOf(min, value)
            max = maxOf(max, value)
        }

        fun minOrZero(): Long = if (count == 0) 0L else min
        fun averageOrZero(): Long = if (count == 0) 0L else sum / count
        fun maxOrZero(): Long = if (count == 0) 0L else max
    }

    private var windowStartedAtMs: Long? = null
    private var callback = Accumulator()
    private var fix = Accumulator()

    @Synchronized
    fun add(nowMs: Long, callbackIntervalMs: Long, fixIntervalMs: Long): Summary? {
        if (windowStartedAtMs == null) windowStartedAtMs = nowMs
        callback.add(callbackIntervalMs)
        fix.add(fixIntervalMs)
        val startedAt = windowStartedAtMs ?: nowMs
        if (nowMs - startedAt < windowMs) return null

        val summary = Summary(
            samples = maxOf(callback.count, fix.count),
            callbackMinMs = callback.minOrZero(),
            callbackAverageMs = callback.averageOrZero(),
            callbackMaxMs = callback.maxOrZero(),
            fixMinMs = fix.minOrZero(),
            fixAverageMs = fix.averageOrZero(),
            fixMaxMs = fix.maxOrZero()
        )
        windowStartedAtMs = nowMs
        callback = Accumulator()
        fix = Accumulator()
        return summary
    }

    @Synchronized
    fun reset() {
        windowStartedAtMs = null
        callback = Accumulator()
        fix = Accumulator()
    }
}

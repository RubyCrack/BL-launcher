package com.ruben.launcherruby.ui.common

internal class FrameIntervalGate(
    minIntervalMs: Long
) {
    private var minIntervalMs = minIntervalMs
    private var lastFrameMs: Long = Long.MIN_VALUE

    init {
        require(minIntervalMs > 0L) { "minIntervalMs must be positive" }
    }

    fun shouldRun(nowMs: Long): Boolean {
        if (delayUntilNextFrame(nowMs) == 0L) {
            lastFrameMs = nowMs
            return true
        }
        return false
    }

    fun reset() {
        lastFrameMs = Long.MIN_VALUE
    }

    fun delayUntilNextFrame(nowMs: Long): Long {
        val previous = lastFrameMs
        if (previous == Long.MIN_VALUE || nowMs < previous) return 0L
        return (minIntervalMs - (nowMs - previous)).coerceAtLeast(0L)
    }

    fun updateInterval(minIntervalMs: Long) {
        require(minIntervalMs > 0L) { "minIntervalMs must be positive" }
        if (this.minIntervalMs == minIntervalMs) return
        this.minIntervalMs = minIntervalMs
    }
}

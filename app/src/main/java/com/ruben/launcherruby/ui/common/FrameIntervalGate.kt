package com.ruben.launcherruby.ui.common

internal class FrameIntervalGate(
    minIntervalMs: Long
) {
    private var minIntervalMs = minIntervalMs
    private var lastFrameMs: Long? = null

    init {
        require(minIntervalMs > 0L) { "minIntervalMs must be positive" }
    }

    fun shouldRun(nowMs: Long): Boolean {
        val previous = lastFrameMs
        if (previous == null || nowMs < previous || nowMs - previous >= minIntervalMs) {
            lastFrameMs = nowMs
            return true
        }
        return false
    }

    fun reset() {
        lastFrameMs = null
    }

    fun delayUntilNextFrame(nowMs: Long): Long {
        val previous = lastFrameMs ?: return 0L
        if (nowMs < previous) return 0L
        return (minIntervalMs - (nowMs - previous)).coerceAtLeast(0L)
    }

    fun updateInterval(minIntervalMs: Long) {
        require(minIntervalMs > 0L) { "minIntervalMs must be positive" }
        if (this.minIntervalMs == minIntervalMs) return
        this.minIntervalMs = minIntervalMs
    }
}

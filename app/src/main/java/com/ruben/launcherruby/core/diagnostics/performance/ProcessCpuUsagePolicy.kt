package com.ruben.launcherruby.core.diagnostics.performance

class ProcessCpuUsagePolicy {
    private var previousElapsedMs: Long? = null
    private var previousProcessCpuMs: Long? = null

    fun sample(elapsedMs: Long, processCpuMs: Long): Double? {
        if (elapsedMs < 0L || processCpuMs < 0L) return null
        val previousElapsed = previousElapsedMs
        val previousCpu = previousProcessCpuMs
        previousElapsedMs = elapsedMs
        previousProcessCpuMs = processCpuMs
        if (previousElapsed == null || previousCpu == null) return null

        val elapsedDelta = elapsedMs - previousElapsed
        val cpuDelta = processCpuMs - previousCpu
        return if (elapsedDelta > 0L && cpuDelta >= 0L) {
            cpuDelta * 100.0 / elapsedDelta
        } else {
            null
        }
    }

    fun reset() {
        previousElapsedMs = null
        previousProcessCpuMs = null
    }
}

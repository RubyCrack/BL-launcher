package com.ruben.launcherruby.hardware.canbus.connection

internal class TelemetryConnectionGate {
    @Volatile private var generation = 0L
    @Volatile
    var isStarted = false
        private set

    fun start(): Long? {
        if (isStarted) return null
        isStarted = true
        return ++generation
    }

    fun accepts(requestGeneration: Long): Boolean =
        isStarted && requestGeneration == generation

    fun stop() {
        if (!isStarted) return
        isStarted = false
        generation++
    }
}

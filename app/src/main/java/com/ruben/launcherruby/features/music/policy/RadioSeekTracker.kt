package com.ruben.launcherruby.features.music.policy

/** Tracks an FM seek until the tuner changes frequency or a bounded timeout elapses. */
class RadioSeekTracker(
    private val timeoutMs: Long,
    private val unknownFrequency: Int = -1
) {
    private var active = false
    private var initialFrequency = unknownFrequency
    private var startedAtMs = 0L

    fun start(frequency: Int, nowMs: Long) {
        active = true
        initialFrequency = frequency
        startedAtMs = nowMs
    }

    fun update(frequency: Int, nowMs: Long): Boolean {
        if (!active) return false
        val frequencyChanged = frequency != unknownFrequency && frequency != initialFrequency
        val withinTimeout = (nowMs - startedAtMs) in 0L until timeoutMs
        if (frequencyChanged || !withinTimeout) reset()
        return active
    }

    fun reset() {
        active = false
        initialFrequency = unknownFrequency
        startedAtMs = 0L
    }
}

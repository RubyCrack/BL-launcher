package com.ruben.launcherruby.features.music.policy

class ActionThrottleGate(private val minIntervalMs: Long) {
    private var lastAcceptedAtMs: Long? = null

    fun tryAcquire(nowMs: Long): Boolean {
        val previous = lastAcceptedAtMs
        if (previous != null && nowMs - previous < minIntervalMs) return false
        lastAcceptedAtMs = nowMs
        return true
    }
}

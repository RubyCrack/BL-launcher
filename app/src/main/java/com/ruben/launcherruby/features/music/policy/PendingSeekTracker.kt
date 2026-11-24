package com.ruben.launcherruby.features.music.policy

import kotlin.math.abs

class PendingSeekTracker(
    private val timeoutMs: Long,
    private val toleranceMs: Long
) {
    private var targetMs: Long? = null
    private var startedAtMs = 0L

    fun start(targetMs: Long, nowMs: Long) {
        this.targetMs = targetMs
        startedAtMs = nowMs
    }

    /** Returns the target while confirmation is pending, or null once confirmed/expired. */
    fun displayOverride(actualPositionMs: Long, nowMs: Long): Long? {
        val target = targetMs ?: return null
        val confirmed = abs(actualPositionMs - target) <= toleranceMs
        val withinTimeout = (nowMs - startedAtMs) in 0L until timeoutMs
        if (confirmed || !withinTimeout) {
            reset()
            return null
        }
        return target
    }

    fun reset() {
        targetMs = null
        startedAtMs = 0L
    }
}

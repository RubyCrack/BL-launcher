package com.ruben.launcherruby.hardware.canbus.policy

internal class BinderReconnectGate {
    private val lock = Any()
    private var generation = 0L
    private var pendingGeneration: Long? = null

    fun request(): Long? = synchronized(lock) {
        if (pendingGeneration != null) return@synchronized null
        (++generation).also { pendingGeneration = it }
    }

    fun consume(requestGeneration: Long): Boolean = synchronized(lock) {
        if (pendingGeneration != requestGeneration) return@synchronized false
        pendingGeneration = null
        true
    }

    fun cancel() = synchronized(lock) {
        generation++
        pendingGeneration = null
    }
}

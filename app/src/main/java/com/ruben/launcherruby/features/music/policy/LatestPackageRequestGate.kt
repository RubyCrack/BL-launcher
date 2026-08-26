package com.ruben.launcherruby.features.music.policy

internal class LatestPackageRequestGate {
    data class Lease(val packageName: String, val generation: Long)

    private val lock = Any()
    private var generation = 0L
    private var active: Lease? = null

    fun acquire(packageName: String): Lease? = synchronized(lock) {
        if (active?.packageName == packageName) return@synchronized null
        Lease(packageName, ++generation).also { active = it }
    }

    fun isCurrent(lease: Lease): Boolean = synchronized(lock) {
        active == lease
    }

    fun release(lease: Lease) {
        synchronized(lock) {
            if (active == lease) active = null
        }
    }

    fun clear() {
        synchronized(lock) {
            generation++
            active = null
        }
    }
}

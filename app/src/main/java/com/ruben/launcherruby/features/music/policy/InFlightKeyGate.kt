package com.ruben.launcherruby.features.music.policy

internal class InFlightKeyGate<K> {
    data class Lease<K>(val key: K, val generation: Long)

    private val lock = Any()
    private val active = mutableMapOf<K, Long>()
    private var generation = 0L

    fun acquire(key: K): Lease<K>? = synchronized(lock) {
        if (active.containsKey(key)) return@synchronized null
        Lease(key, ++generation).also { active[key] = it.generation }
    }

    fun isCurrent(lease: Lease<K>): Boolean = synchronized(lock) {
        active[lease.key] == lease.generation
    }

    fun release(lease: Lease<K>) {
        synchronized(lock) {
            if (active[lease.key] == lease.generation) active.remove(lease.key)
        }
    }

    fun clear() {
        synchronized(lock) {
            generation++
            active.clear()
        }
    }
}

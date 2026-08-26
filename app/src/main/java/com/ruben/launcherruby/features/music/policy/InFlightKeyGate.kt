package com.ruben.launcherruby.features.music.policy

internal class InFlightKeyGate<K> {
    private val lock = Any()
    private val keys = mutableSetOf<K>()

    fun acquire(key: K): Boolean = synchronized(lock) {
        keys.add(key)
    }

    fun release(key: K) {
        synchronized(lock) {
            keys.remove(key)
        }
    }

    fun clear() {
        synchronized(lock) {
            keys.clear()
        }
    }
}

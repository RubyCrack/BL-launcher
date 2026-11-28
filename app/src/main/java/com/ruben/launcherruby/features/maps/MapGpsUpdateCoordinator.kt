package com.ruben.launcherruby.features.maps

/** Coalesces GPS updates so Main receives only the latest pending sample. */
internal class MapGpsUpdateCoordinator<T : Any>(
    private val schedule: (Runnable) -> Boolean,
    private val deliver: (T) -> Unit
) {
    private val lock = Any()
    private var latest: T? = null
    private var pending = false
    private var released = false

    private val delivery = Runnable {
        val value = synchronized(lock) {
            if (released) {
                latest = null
                pending = false
                return@Runnable
            }
            val current = latest
            latest = null
            pending = false
            current
        }

        if (value != null) {
            deliver(value)
        }

        synchronized(lock) {
            if (!released && latest != null) {
                schedulePendingDeliveryLocked()
            }
        }
    }

    fun submit(value: T) {
        synchronized(lock) {
            if (released) return
            latest = value
            schedulePendingDeliveryLocked()
        }
    }

    fun clearPending() {
        synchronized(lock) { latest = null }
    }

    fun release() {
        synchronized(lock) {
            released = true
            latest = null
            pending = false
        }
    }

    private fun schedulePendingDeliveryLocked() {
        if (released || pending) return
        pending = true
        if (!schedule(delivery)) pending = false
    }
}

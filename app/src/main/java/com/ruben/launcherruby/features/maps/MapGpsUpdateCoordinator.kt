package com.ruben.launcherruby.features.maps

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Coalesces GPS updates so Main receives only the latest pending sample. */
internal class MapGpsUpdateCoordinator<T : Any>(
    private val schedule: (Runnable) -> Boolean,
    private val deliver: (T) -> Unit
) {
    private val latest = AtomicReference<T?>(null)
    private val pending = AtomicBoolean(false)
    private val released = AtomicBoolean(false)

    private val delivery = Runnable {
        if (released.get()) {
            latest.set(null)
            pending.set(false)
            return@Runnable
        }

        val value = latest.getAndSet(null)
        pending.set(false)
        if (value != null && !released.get()) {
            deliver(value)
        }

        if (latest.get() != null) schedulePendingDelivery()
    }

    fun submit(value: T) {
        if (released.get()) return
        latest.set(value)
        if (released.get()) {
            latest.set(null)
            return
        }
        schedulePendingDelivery()
    }

    fun release() {
        released.set(true)
        latest.set(null)
        pending.set(false)
    }

    private fun schedulePendingDelivery() {
        if (released.get() || !pending.compareAndSet(false, true)) return
        if (!schedule(delivery)) pending.set(false)
    }
}

package com.ruben.launcherruby.hardware.canbus.policy

import java.util.concurrent.atomic.AtomicLong

internal class ConnectionGeneration {
    private val generation = AtomicLong(0L)

    fun next(): Long = generation.incrementAndGet()

    fun invalidate() {
        generation.incrementAndGet()
    }

    fun isCurrent(candidate: Long): Boolean = generation.get() == candidate

    fun consumeIfCurrent(candidate: Long): Boolean =
        generation.compareAndSet(candidate, candidate + 1L)
}

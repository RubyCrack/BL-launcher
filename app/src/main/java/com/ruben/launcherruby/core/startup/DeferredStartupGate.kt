package com.ruben.launcherruby.core.startup

import java.util.concurrent.atomic.AtomicBoolean

/** Allows non-critical process work to be released exactly once after Home is visible. */
class DeferredStartupGate {
    private val released = AtomicBoolean(false)

    fun tryRelease(): Boolean = released.compareAndSet(false, true)
}

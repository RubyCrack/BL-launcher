package com.ruben.launcherruby.core.startup

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Returns missing clients at the deadline; startup never waits indefinitely for OEM services. */
internal suspend fun awaitDeferredClients(
    isReady: (DeferredClientStep) -> Boolean,
    timeoutMs: Long = 5_000L
): Set<DeferredClientStep> {
    var missing = DeferredClientStep.entries.filterNot(isReady).toSet()
    withTimeoutOrNull(timeoutMs) {
        while (missing.isNotEmpty()) {
            delay(100L)
            missing = DeferredClientStep.entries.filterNot(isReady).toSet()
        }
    }
    return missing
}

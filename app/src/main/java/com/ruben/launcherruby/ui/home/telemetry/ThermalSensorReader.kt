package com.ruben.launcherruby.ui.home.telemetry

import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** A stalled kernel read occupies one process worker, never a queue of Activity callbacks. */
internal class ThermalSensorReader(private val sample: () -> ThermalZonePolicy.Reading?) {
    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.telemetry)
    private var pending: Deferred<ThermalZonePolicy.Reading?>? = null
    private var pendingRevision = 0L

    suspend fun read(powerRevision: Long, timeoutMs: Long = 2_000L): ThermalZonePolicy.Reading? {
        val task = synchronized(this) {
            val running = pending?.takeUnless { it.isCompleted }
            if (running != null) {
                if (pendingRevision != powerRevision) return null
                running
            } else {
                pendingRevision = powerRevision
                scope.async { sample() }.also { pending = it }
            }
        }
        // Cancelling a waiter cannot interrupt every sysfs driver; keep the same worker until it returns.
        return withTimeoutOrNull(timeoutMs) { task.await() }
    }
}

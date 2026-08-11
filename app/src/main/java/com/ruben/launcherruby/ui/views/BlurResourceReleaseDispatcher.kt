package com.ruben.launcherruby.ui.views

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal class BlurResourceReleaseDispatcher(
    dispatcher: CoroutineDispatcher,
    private val release: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val stateLock = Any()
    private var requestedGeneration = 0L
    private var workerScheduled = false

    fun request() {
        val shouldSchedule = synchronized(stateLock) {
            requestedGeneration++
            if (workerScheduled) {
                false
            } else {
                workerScheduled = true
                true
            }
        }
        if (shouldSchedule) scope.launch { drainRequests() }
    }

    private fun drainRequests() {
        while (true) {
            val generation = synchronized(stateLock) { requestedGeneration }
            release()
            val caughtUp = synchronized(stateLock) {
                if (generation == requestedGeneration) {
                    workerScheduled = false
                    true
                } else {
                    false
                }
            }
            if (caughtUp) return
        }
    }
}

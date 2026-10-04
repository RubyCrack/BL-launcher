package com.ruben.launcherruby.features.music.session

import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Main-thread owner of the wait task. Playback decisions remain in MusicAutoResumeController. */
internal class MusicAutoResumeWaitController(
    private val controller: MusicAutoResumeController,
    private val scopeProvider: () -> CoroutineScope,
    private val currentSession: () -> MusicAutoResumeSession?,
    private val dispatcher: CoroutineDispatcher = DispatcherProvider.main,
    private val waitForNextPoll: suspend (Long) -> Unit = { delay(it) }
) {
    private var waitJob: Job? = null

    fun ensureRunning() {
        if (waitJob?.isActive == true || !controller.hasPendingRequests()) return
        waitJob = scopeProvider().launch(dispatcher) {
            while (isActive && controller.hasPendingRequests()) {
                controller.expire()
                controller.evaluate(currentSession())
                if (controller.hasPendingRequests()) waitForNextPoll(POLL_INTERVAL_MS)
            }
        }
    }

    fun cancel(packageName: String, reason: String) {
        if (controller.cancel(packageName, reason)) stopIfIdle()
    }

    fun discard(packageName: String) {
        if (controller.discard(packageName)) stopIfIdle()
    }

    fun clear() {
        waitJob?.cancel()
        waitJob = null
        controller.clear()
    }

    private fun stopIfIdle() {
        if (controller.hasPendingRequests()) return
        waitJob?.cancel()
        waitJob = null
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1_000L
    }
}

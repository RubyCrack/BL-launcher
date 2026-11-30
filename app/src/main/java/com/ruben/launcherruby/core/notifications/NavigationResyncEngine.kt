package com.ruben.launcherruby.core.notifications

import android.service.notification.StatusBarNotification
import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationPayload
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Coordinates active navigation resynchronization with bounded in-flight buffering and retries. */
internal class NavigationResyncEngine(
    private val stateLock: Any,
    private val readExecutor: IsolatedBlockingCallExecutor = sharedReads
) {
    data class Event(val key: String, val payload: NavigationNotificationPayload?, val atMs: Long)

    class Session {
        val events = mutableListOf<Event>()
        var overflowed = false
    }

    enum class FinishOutcome { APPLIED, RETRY, STOP }

    private var activeResync: Session? = null
    private val retryScope = CoroutineScope(SupervisorJob())
    private var retryJob: Job? = null

    fun record(event: Event) {
        val resync = activeResync ?: return
        if (resync.overflowed) return
        if (resync.events.size == NAVIGATION_RESYNC_MAX_EVENTS) {
            resync.events.clear()
            resync.overflowed = true
        } else {
            resync.events.add(event)
        }
    }

    fun cancelRetry() {
        activeResync = null
        retryJob?.cancel()
        retryJob = null
    }

    fun destroy() {
        cancelRetry()
        retryScope.cancel()
    }

    fun runResync(
        canProceed: () -> Boolean,
        readSnapshot: () -> Array<StatusBarNotification>?,
        retryDispatcher: CoroutineDispatcher,
        retryBusyObserver: () -> Unit,
        retryRead: suspend (() -> Array<StatusBarNotification>?) -> Array<StatusBarNotification>?,
        applySnapshot: (Array<StatusBarNotification>, List<Event>) -> Unit
    ) {
        val resync = beginLocked(canProceed) ?: return
        val active = readSnapshot()
        if (finish(resync, active, canProceed, applySnapshot) == FinishOutcome.RETRY) {
            synchronized(stateLock) {
                if (canProceed() && retryJob?.isActive != true) {
                    retryJob = retryScope.launch(retryDispatcher) {
                        retryLoop(canProceed, readSnapshot, retryBusyObserver, retryRead, applySnapshot)
                    }
                }
            }
        }
    }

    private fun beginLocked(canProceed: () -> Boolean, exhaustedRetry: Job? = null): Session? =
        synchronized(stateLock) {
            if (!canProceed()) return@synchronized null
            if (activeResync != null) {
                if (retryJob === exhaustedRetry) retryJob = null
                return@synchronized null
            }
            Session().also { activeResync = it }
        }

    private suspend fun retryLoop(
        canProceed: () -> Boolean,
        readSnapshot: () -> Array<StatusBarNotification>?,
        retryBusyObserver: () -> Unit,
        retryRead: suspend (() -> Array<StatusBarNotification>?) -> Array<StatusBarNotification>?,
        applySnapshot: (Array<StatusBarNotification>, List<Event>) -> Unit
    ) {
        val currentJob = currentCoroutineContext()[Job]
        repeat(MAX_RETRY_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(attempt * 1_000L)
            val resync = beginLocked(canProceed, if (attempt == MAX_RETRY_ATTEMPTS - 1) currentJob else null)
            if (resync == null) {
                retryBusyObserver()
                if (!synchronized(stateLock) { canProceed() }) return
                return@repeat
            }
            val outcome = try {
                val active = retryRead { readSnapshot() }
                finish(resync, active, canProceed, applySnapshot, currentJob, attempt == MAX_RETRY_ATTEMPTS - 1)
            } finally {
                synchronized(stateLock) {
                    if (activeResync === resync) activeResync = null
                }
            }
            if (outcome != FinishOutcome.RETRY) return
        }
    }

    private fun finish(
        resync: Session,
        active: Array<StatusBarNotification>?,
        canProceed: () -> Boolean,
        applySnapshot: (Array<StatusBarNotification>, List<Event>) -> Unit,
        retryOwner: Job? = null,
        lastAttempt: Boolean = false
    ): FinishOutcome = synchronized(stateLock) {
        if (activeResync !== resync) return@synchronized FinishOutcome.STOP
        activeResync = null
        if (retryOwner != null && retryJob === retryOwner &&
            (lastAttempt || active != null && !resync.overflowed)) {
            retryJob = null
        }
        if (!canProceed()) return@synchronized FinishOutcome.STOP
        if (active == null || resync.overflowed) return@synchronized FinishOutcome.RETRY
        applySnapshot(active, resync.events.toList())
        FinishOutcome.APPLIED
    }

    suspend fun defaultRetryRead(read: () -> Array<StatusBarNotification>?): Array<StatusBarNotification>? =
        readExecutor.run(READ_TIMEOUT_MS) { read() }

    private companion object {
        const val MAX_RETRY_ATTEMPTS = 3
        const val READ_TIMEOUT_MS = 3_000L
        val sharedReads = IsolatedBlockingCallExecutor("NavigationResync", queueCapacity = 1)
    }
}

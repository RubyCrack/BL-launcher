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

    private sealed interface BeginResult {
        class Started(val session: Session) : BeginResult
        data object Busy : BeginResult
        data object Stopped : BeginResult
    }

    private var activeResync: Session? = null
    private val retryScope = CoroutineScope(SupervisorJob())
    private var retryJob: Job? = null
    private var retryPending = false

    fun record(event: Event) = synchronized(stateLock) {
        val resync = activeResync ?: return@synchronized
        if (resync.overflowed) return@synchronized
        if (resync.events.size == NAVIGATION_RESYNC_MAX_EVENTS) {
            resync.events.clear()
            resync.overflowed = true
        } else {
            resync.events.add(event)
        }
    }

    fun cancelRetry() = synchronized(stateLock) {
        activeResync = null
        retryPending = false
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
        val resync = (beginLocked(canProceed) as? BeginResult.Started)?.session ?: return
        val outcome = try {
            val active = readSnapshot()
            finish(resync, active, canProceed, applySnapshot)
        } finally {
            synchronized(stateLock) {
                if (activeResync === resync) activeResync = null
            }
        }
        if (outcome == FinishOutcome.RETRY) {
            synchronized(stateLock) {
                if (canProceed()) {
                    if (retryJob?.isActive == true) {
                        retryPending = true
                    } else {
                        retryPending = false
                        retryJob = launchRetry(
                            retryDispatcher, canProceed, readSnapshot, retryBusyObserver, retryRead, applySnapshot
                        )
                    }
                }
            }
        }
    }

    private fun launchRetry(
        retryDispatcher: CoroutineDispatcher,
        canProceed: () -> Boolean,
        readSnapshot: () -> Array<StatusBarNotification>?,
        retryBusyObserver: () -> Unit,
        retryRead: suspend (() -> Array<StatusBarNotification>?) -> Array<StatusBarNotification>?,
        applySnapshot: (Array<StatusBarNotification>, List<Event>) -> Unit
    ): Job = retryScope.launch(retryDispatcher) {
        retryLoop(retryDispatcher, canProceed, readSnapshot, retryBusyObserver, retryRead, applySnapshot)
    }

    private fun beginLocked(canProceed: () -> Boolean, clearPending: Boolean = false): BeginResult =
        synchronized(stateLock) {
            if (!canProceed()) return@synchronized BeginResult.Stopped
            if (activeResync != null) return@synchronized BeginResult.Busy
            if (clearPending) retryPending = false
            BeginResult.Started(Session().also { activeResync = it })
        }

    private suspend fun retryLoop(
        retryDispatcher: CoroutineDispatcher,
        canProceed: () -> Boolean,
        readSnapshot: () -> Array<StatusBarNotification>?,
        retryBusyObserver: () -> Unit,
        retryRead: suspend (() -> Array<StatusBarNotification>?) -> Array<StatusBarNotification>?,
        applySnapshot: (Array<StatusBarNotification>, List<Event>) -> Unit
    ) {
        val currentJob = currentCoroutineContext()[Job]
        try {
            repeat(MAX_RETRY_ATTEMPTS) { attempt ->
                if (attempt > 0) delay(attempt * 1_000L)
                var begin = beginLocked(canProceed, clearPending = true)
                if (begin == BeginResult.Busy) {
                    retryBusyObserver()
                    begin = beginLocked(canProceed, clearPending = true)
                }
                val resync = when (begin) {
                    is BeginResult.Started -> begin.session
                    BeginResult.Busy -> return@repeat
                    BeginResult.Stopped -> return
                }
                val outcome = try {
                    val active = retryRead { readSnapshot() }
                    finish(resync, active, canProceed, applySnapshot)
                } finally {
                    synchronized(stateLock) {
                        if (activeResync === resync) activeResync = null
                    }
                }
                if (outcome != FinishOutcome.RETRY) return
            }
        } finally {
            synchronized(stateLock) {
                if (retryJob === currentJob) {
                    if (retryPending && canProceed()) {
                        retryPending = false
                        retryJob = launchRetry(
                            retryDispatcher, canProceed, readSnapshot, retryBusyObserver, retryRead, applySnapshot
                        )
                    } else {
                        retryPending = false
                        retryJob = null
                    }
                }
            }
        }
    }

    private fun finish(
        resync: Session,
        active: Array<StatusBarNotification>?,
        canProceed: () -> Boolean,
        applySnapshot: (Array<StatusBarNotification>, List<Event>) -> Unit
    ): FinishOutcome = synchronized(stateLock) {
        if (activeResync !== resync) return@synchronized FinishOutcome.STOP
        activeResync = null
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

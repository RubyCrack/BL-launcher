package com.ruben.launcherruby.core.notifications

import android.service.notification.StatusBarNotification
import android.util.Log
import com.ruben.launcherruby.core.concurrent.IsolatedBlockingCallExecutor
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationPayload
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
        // Only the last change per key matters for the memory optimizer.
        val packages = mutableMapOf<String, String?>()
        var overflowed = false
    }

    private var activeResync: Session? = null
    private val scope = CoroutineScope(SupervisorJob())
    private var job: Job? = null

    fun record(key: String, packageName: String?, navigation: Event?) = synchronized(stateLock) {
        val session = activeResync ?: return@synchronized
        if (session.overflowed) return@synchronized
        session.packages[key] = packageName
        if (navigation != null) session.events.add(navigation)
        if (session.packages.size > NAVIGATION_RESYNC_MAX_EVENTS || session.events.size > NAVIGATION_RESYNC_MAX_EVENTS) {
            session.packages.clear()
            session.events.clear()
            session.overflowed = true
        }
    }

    fun cancelResync() = synchronized(stateLock) {
        activeResync = null
        job?.cancel()
        job = null
    }

    fun destroy() {
        cancelResync()
        scope.cancel()
    }

    fun runResync(
        canProceed: () -> Boolean,
        dispatcher: CoroutineDispatcher,
        readSnapshot: suspend () -> Array<StatusBarNotification>?,
        onReadFailed: () -> Unit = {},
        applySnapshot: (Array<StatusBarNotification>, Session) -> Unit
    ) {
        val pending = synchronized(stateLock) {
            if (!canProceed() || activeResync != null) return
            // A new wake supersedes a delayed retry, but never interrupts a read in progress.
            job?.cancel()
            // Buffer callbacks from the moment the work is queued.
            activeResync = Session()
            scope.launch(dispatcher, start = CoroutineStart.LAZY) {
                val owner = coroutineContext[Job]
                try {
                    for (waitMs in READ_DELAYS_MS) {
                        delay(waitMs)
                        val session = synchronized(stateLock) {
                            if (job !== owner || !canProceed()) return@launch
                            activeResync ?: Session().also { activeResync = it }
                        }
                        val active = readSnapshot()
                        synchronized(stateLock) {
                            if (activeResync !== session || !canProceed()) return@launch
                            activeResync = null
                            if (active != null && !session.overflowed) {
                                applySnapshot(active, session)
                                return@launch
                            }
                            onReadFailed()
                        }
                    }
                    Log.w("NavigationResync", "Active notification resync failed after ${READ_DELAYS_MS.size} attempts")
                } finally {
                    synchronized(stateLock) {
                        if (job === owner) {
                            activeResync = null
                            job = null
                        }
                    }
                }
            }.also { job = it }
        }
        pending.start()
    }

    suspend fun read(read: () -> Array<StatusBarNotification>?): Array<StatusBarNotification>? =
        readExecutor.run(READ_TIMEOUT_MS) { read() }

    private companion object {
        // Second 0L triggers an immediate retry after a transient failure/overflow before backoff.
        val READ_DELAYS_MS = longArrayOf(0L, 0L, 1_000L, 2_000L)
        const val READ_TIMEOUT_MS = 3_000L
        val sharedReads = IsolatedBlockingCallExecutor("NavigationResync", queueCapacity = 1)
    }
}

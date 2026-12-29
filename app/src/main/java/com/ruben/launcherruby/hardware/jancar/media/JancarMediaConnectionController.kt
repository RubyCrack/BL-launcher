package com.ruben.launcherruby.hardware.jancar.media

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.hardware.jancar.connection.pingBinderBounded
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
internal class JancarMediaConnectionController(
    private val scope: CoroutineScope,
    private val onBinderReady: (IBinder) -> Boolean,
    private val onBinderLost: (String) -> Unit,
    private val onPoll: (IBinder) -> Unit,
    private val onDiagnostic: (String) -> Unit,
    private val wakeContext: CoroutineContext = DispatcherProvider.io,
    private val binderLock: Any = Any(),
    private val onPowerSuspended: () -> Unit = {}
) {
    private val serviceBindingLock = Any()
    private var bound = false
    private var appContext: Context? = null
    private var binder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null
    private var connectionGeneration = 0L
    @Volatile private var powerAwake = true
    @Volatile private var powerRevision = 0L
    private var wakeProbe: Job? = null
    private var pollJob: Job? = null
    private var readyBinder: IBinder? = null
    private var registrationJob: Job? = null
    private val reconnect: ServiceReconnectController = ServiceReconnectController.onScope(scope = scope) {
        if (!scope.isActive || !powerAwake) return@onScope
        synchronized(serviceBindingLock) {
            val targetContext = synchronized(binderLock) {
                if (!powerAwake) return@onScope
                val current = binder?.takeIf { it.isBinderAlive }
                if (current != null) {
                    registerCallback(current)
                    null
                } else {
                    appContext
                }
            }
            targetContext?.let { rebindLocked(it, "retry") }
        }
    }

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { reconnect.connected() }
    }

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (!synchronized(binderLock) { bound && powerAwake }) return
            onDiagnostic("IMEDIA_SERVICE_CONNECTED component=$name")
            if (installBinder(service)) {
                val invalidated = synchronized(binderLock) {
                    if (binder !== service) return@synchronized null
                    if (!bound || !powerAwake) {
                        return@synchronized disconnectLocked("connection_invalidated")
                    }
                    reconnect.cancelPending()
                    startPolling()
                    registerCallback(service)
                    null
                }
                unlink(invalidated)
            } else {
                if (synchronized(binderLock) { bound && powerAwake && binder == null }) reconnect.schedule()
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            if (!synchronized(binderLock) { bound }) return
            onDiagnostic("IMEDIA_SERVICE_DISCONNECTED component=$name")
            disconnect("service_disconnected")
            reconnect.schedule()
        }

        override fun onBindingDied(name: ComponentName) {
            onDiagnostic("IMEDIA_BINDING_DIED component=$name")
            releaseBinding("binding_died")
        }

        override fun onNullBinding(name: ComponentName) {
            onDiagnostic("IMEDIA_NULL_BINDING component=$name")
            releaseBinding("null_binding")
        }

        private fun releaseBinding(event: String) {
            scope.launch {
                synchronized(serviceBindingLock) {
                    val (contextToUnbind, detached) = synchronized(binderLock) {
                        if (!bound) return@launch
                        val ctx = appContext
                        bound = false
                        ctx to disconnectLocked(event)
                    }
                    unlink(detached)
                    runCatching { contextToUnbind?.unbindService(connection) }
                    reconnect.schedule()
                }
            }
        }
    }

    fun start(context: Context) {
        synchronized(serviceBindingLock) { startLocked(context) }
    }

    private fun startLocked(context: Context) {
        val applicationContext = context.applicationContext
        val shouldBind = synchronized(binderLock) {
            appContext = applicationContext
            if (!powerAwake || bound) return
            bound = true
            true
        }
        if (!shouldBind) return
        val intent = Intent(SERVICE_ACTION).setComponent(
            ComponentName(SERVICE_PACKAGE, SERVICE_CLASS)
        )
        val accepted = runCatching {
            applicationContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            onDiagnostic("IMEDIA_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        if (!accepted) {
            synchronized(binderLock) { if (binder == null) bound = false }
            reconnect.schedule()
        }
        onDiagnostic("IMEDIA_BIND_REQUEST accepted=$accepted component=$SERVICE_PACKAGE/$SERVICE_CLASS")
    }

    fun setPowerAwake(context: Context, awake: Boolean) {
        val wakeState = synchronized(binderLock) {
            if (powerAwake == awake) return
            powerAwake = awake
            val revision = ++powerRevision
            wakeProbe?.cancel()
            wakeProbe = null
            reconnect.setEnabled(awake)
            if (!awake) {
                registrationJob?.cancel()
                registrationJob = null
                stopPolling()
                onPowerSuspended()
                return
            }

            reconnect.connected()
            appContext ?: return
            val service = binder
            if (service == null) {
                null to revision
            } else {
                (service to connectionGeneration) to revision
            }
        }
        val targetContext = context.applicationContext
        val (serviceWithGen, revision) = wakeState
        if (serviceWithGen == null) {
            synchronized(serviceBindingLock) {
                if (synchronized(binderLock) { powerAwake && powerRevision == revision && binder == null }) {
                    rebindLocked(targetContext, "wake_rebind")
                }
            }
            return
        }
        val (service, token) = serviceWithGen
        fun isCurrentWake() = powerAwake && powerRevision == revision &&
            binder === service && connectionGeneration == token
        val job = scope.launch(wakeContext) {
            if (!synchronized(binderLock) { isCurrentWake() }) return@launch
            val alive = service.pingBinderBounded()
            synchronized(serviceBindingLock) {
                val deadRebind = synchronized(binderLock) {
                    if (!isCurrentWake()) return@launch
                    if (!alive) {
                        val detached = disconnectLocked("wake_dead")
                        val hadBound = bound
                        bound = false
                        detached to hadBound
                    } else {
                        startPolling()
                        if (readyBinder !== service) registerCallback(service)
                        null
                    }
                }
                if (deadRebind != null) {
                    unlink(deadRebind.first)
                    if (deadRebind.second) runCatching { targetContext.unbindService(connection) }
                    startLocked(targetContext)
                }
            }
        }
        synchronized(binderLock) {
            if (isCurrentWake()) wakeProbe = job else job.cancel()
        }
    }

    private fun rebindLocked(context: Context, event: String) {
        val (contextToUnbind, detached) = synchronized(binderLock) {
            val ctx = appContext.takeIf { bound }
            bound = false
            ctx to disconnectLocked(event)
        }
        unlink(detached)
        runCatching { contextToUnbind?.unbindService(connection) }
        startLocked(context)
    }

    fun <T> withCurrentBinder(service: IBinder, generation: Long, block: () -> T): T? =
        synchronized(binderLock) {
            if (!powerAwake || binder !== service || connectionGeneration != generation) null else block()
        }

    fun generationFor(service: IBinder): Long? = synchronized(binderLock) {
        connectionGeneration.takeIf { powerAwake && binder === service }
    }

    fun onDeadBinder(deadBinder: IBinder, generation: Long) =
        retireBinder(deadBinder, generation, "dead_object")

    fun isStartupReady(): Boolean = synchronized(binderLock) { binder != null && readyBinder === binder }

    fun retryIfExhausted() {
        if (scope.isActive && !isStartupReady()) reconnect.retryIfExhausted()
    }

    private fun registerCallback(service: IBinder): Unit = synchronized(binderLock) {
        if (!powerAwake || binder !== service || registrationJob?.isActive == true) return
        val generation = connectionGeneration
        registrationJob = scope.launch {
            if (generationFor(service) != generation) return@launch
            val registered = onBinderReady(service)
            if (!isActive) return@launch
            synchronized(binderLock) {
                if (!powerAwake || binder !== service || connectionGeneration != generation) return@synchronized
                if (registered) {
                    readyBinder = service
                    reconnect.connected()
                } else reconnect.schedule()
            }
        }
    }

    fun activeBinder(): IBinder? = synchronized(binderLock) { binder.takeIf { powerAwake } }

    internal fun isPollingActive(): Boolean = synchronized(binderLock) {
        pollJob?.isActive == true
    }

    private fun installBinder(next: IBinder): Boolean {
        val (generation, recipient, previous) = synchronized(binderLock) {
            if (!bound || !powerAwake) return false
            registrationJob?.cancel()
            registrationJob = null
            val previous = detachDeathRecipientLocked()
            val generation = ++connectionGeneration
            val recipient = IBinder.DeathRecipient { retireBinder(next, generation, "binder_died") }
            binder = next
            readyBinder = null
            deathRecipient = recipient
            Triple(generation, recipient, previous)
        }
        unlink(previous)
        val linked = runCatching { next.linkToDeath(recipient, 0) }.onFailure { error ->
            onDiagnostic("IMEDIA_LINK_DEATH_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.isSuccess
        if (!linked) {
            val detached = synchronized(binderLock) {
                if (binder === next && connectionGeneration == generation) disconnectLocked("link_death_failed")
                else null
            }
            unlink(detached)
            return false
        }
        val stillCurrent = synchronized(binderLock) {
            binder === next && connectionGeneration == generation
        }
        if (!stillCurrent) {
            runCatching { next.unlinkToDeath(recipient, 0) }
            return false
        }
        return true
    }

    private fun retireBinder(deadBinder: IBinder, generation: Long, event: String) {
        val disconnected = synchronized(binderLock) {
            if (binder !== deadBinder || connectionGeneration != generation) return
            if (event == "binder_died") onDiagnostic("IMEDIA_BINDER_DIED")
            disconnectLocked(event)
        }
        unlink(disconnected)
        reconnect.schedule()
    }

    private fun disconnect(event: String) {
        val previous = synchronized(binderLock) { disconnectLocked(event) }
        unlink(previous)
    }

    private fun disconnectLocked(event: String): Pair<IBinder, IBinder.DeathRecipient>? {
        connectionGeneration++
        registrationJob?.cancel()
        registrationJob = null
        val previous = detachDeathRecipientLocked()
        binder = null
        readyBinder = null
        stopPolling()
        onBinderLost(event)
        return previous
    }

    private fun detachDeathRecipientLocked(): Pair<IBinder, IBinder.DeathRecipient>? {
        val current = binder
        val recipient = deathRecipient
        deathRecipient = null
        return if (current != null && recipient != null) current to recipient else null
    }

    private fun unlink(detached: Pair<IBinder, IBinder.DeathRecipient>?) {
        val (current, recipient) = detached ?: return
        runCatching { current.unlinkToDeath(recipient, 0) }
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            JancarMcuEventMonitor.state.map { it.powerAwake to it.powerRevision }
                .distinctUntilChanged().collectLatest { (awake, _) ->
                    if (!awake) return@collectLatest
                    while (isActive) {
                        val current = activeBinder() ?: break
                        onPoll(current)
                        delay(POLL_INTERVAL_MS)
                    }
                }
        }
    }

    private fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private companion object {
        const val SERVICE_PACKAGE = "com.jancar.services"
        const val SERVICE_CLASS = "com.jancar.services.media.MediaService"
        const val SERVICE_ACTION = "com.jancar.services.action.media"
        const val POLL_INTERVAL_MS = 1_000L
    }
}

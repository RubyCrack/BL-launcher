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
    private val reconnect: ServiceReconnectController = ServiceReconnectController.onMainThread {
        if (!scope.isActive || !powerAwake) return@onMainThread
        synchronized(binderLock) {
            if (!powerAwake) return@synchronized
            val current = binder?.takeIf { it.isBinderAlive }
            if (current != null) registerCallback(current)
            else appContext?.let { rebind(it, "retry") }
        }
    }

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { reconnect.connected() }
    }

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) = synchronized(binderLock) {
            if (!bound || !powerAwake) return@synchronized
            onDiagnostic("IMEDIA_SERVICE_CONNECTED component=$name")
            if (installBinder(service)) {
                reconnect.cancelPending()
                startPolling()
                registerCallback(service)
            } else {
                disconnect("link_death_failed")
                reconnect.schedule()
            }
        }

        override fun onServiceDisconnected(name: ComponentName) = synchronized(binderLock) {
            if (!bound) return@synchronized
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

        private fun releaseBinding(event: String) = synchronized(binderLock) {
            if (!bound) return@synchronized
            disconnect(event)
            unbind()
            reconnect.schedule()
        }
    }

    fun start(context: Context): Unit = synchronized(binderLock) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        if (!powerAwake || bound) return@synchronized
        val intent = Intent(SERVICE_ACTION).setComponent(
            ComponentName(SERVICE_PACKAGE, SERVICE_CLASS)
        )
        bound = runCatching {
            applicationContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            onDiagnostic("IMEDIA_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        if (!bound) reconnect.schedule()
        onDiagnostic("IMEDIA_BIND_REQUEST accepted=$bound component=$SERVICE_PACKAGE/$SERVICE_CLASS")
    }

    fun setPowerAwake(context: Context, awake: Boolean): Unit = synchronized(binderLock) {
        if (powerAwake == awake) return@synchronized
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
            return@synchronized
        }

        reconnect.connected()
        appContext ?: return@synchronized
        val targetContext = context.applicationContext
        val service = binder
        if (service == null) {
            rebind(targetContext, "wake_rebind")
            return@synchronized
        }
        val token = connectionGeneration
        fun isCurrentWake() = powerAwake && powerRevision == revision &&
            binder === service && connectionGeneration == token
        wakeProbe = scope.launch(wakeContext) {
            if (!synchronized(binderLock) { isCurrentWake() }) return@launch
            val alive = service.pingBinderBounded()
            synchronized(binderLock) {
                if (!isCurrentWake()) return@launch
                if (!alive) rebind(targetContext, "wake_rebind")
                else {
                    startPolling()
                    if (readyBinder !== service) registerCallback(service)
                }
            }
        }
    }

    private fun rebind(context: Context, event: String) {
        disconnect(event)
        unbind()
        start(context)
    }

    private fun unbind() {
        if (!bound) return
        bound = false
        runCatching { appContext?.unbindService(connection) }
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

    private fun installBinder(next: IBinder): Boolean = synchronized(binderLock) {
        if (!powerAwake) return@synchronized false
        registrationJob?.cancel()
        registrationJob = null
        unlinkCurrentDeathRecipient()
        val generation = ++connectionGeneration
        val recipient = IBinder.DeathRecipient { retireBinder(next, generation, "binder_died") }
        binder = next
        readyBinder = null
        deathRecipient = recipient
        runCatching { next.linkToDeath(recipient, 0) }.onFailure { error ->
            onDiagnostic("IMEDIA_LINK_DEATH_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.isSuccess && binder === next && connectionGeneration == generation
    }

    private fun retireBinder(deadBinder: IBinder, generation: Long, event: String) = synchronized(binderLock) {
        if (binder !== deadBinder || connectionGeneration != generation) return@synchronized
        if (event == "binder_died") onDiagnostic("IMEDIA_BINDER_DIED")
        disconnect(event)
        reconnect.schedule()
    }

    private fun disconnect(event: String) {
        connectionGeneration++
        registrationJob?.cancel()
        registrationJob = null
        unlinkCurrentDeathRecipient()
        binder = null
        readyBinder = null
        deathRecipient = null
        stopPolling()
        onBinderLost(event)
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

    private fun unlinkCurrentDeathRecipient() {
        val current = binder ?: return
        val recipient = deathRecipient ?: return
        runCatching { current.unlinkToDeath(recipient, 0) }
    }

    private companion object {
        const val SERVICE_PACKAGE = "com.jancar.services"
        const val SERVICE_CLASS = "com.jancar.services.media.MediaService"
        const val SERVICE_ACTION = "com.jancar.services.action.media"
        const val POLL_INTERVAL_MS = 1_000L
    }
}

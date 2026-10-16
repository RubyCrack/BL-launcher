package com.ruben.launcherruby.hardware.jancar.media

import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class JancarMediaConnectionController(
    private val scope: CoroutineScope,
    private val onBinderReady: (IBinder) -> Unit,
    private val onBinderLost: (String) -> Unit,
    private val onPoll: (IBinder) -> Unit,
    private val onDiagnostic: (String) -> Unit
) {
    private val gate = JancarMediaConnectionGate()
    private val binderLock = Any()
    private val pollLock = Any()
    private var appContext: Context? = null
    private var binder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null
    private var pollJob: Job? = null
    private var readyBinder: IBinder? = null
    private val reconnect: ServiceReconnectController = ServiceReconnectController.onMainThread {
        if (!scope.isActive) return@onMainThread
        appContext?.let { context ->
            disconnect("retry", releaseBinding = true, notifyClient = true)
            runCatching { context.unbindService(connection) }
            start(context)
        }
    }


    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { reconnect.connected() }
    }

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            onDiagnostic("IMEDIA_SERVICE_CONNECTED component=$name")
            reconnect.connected()
            installBinder(service)
            if (gate.onConnected()) startPolling()
            // El callback hace IPC síncrono y no debe ejecutarse en el hilo principal.
            scope.launch {
                if (activeBinder() === service) {
                    onBinderReady(service)
                    synchronized(binderLock) { if (binder === service) readyBinder = service }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            onDiagnostic("IMEDIA_SERVICE_DISCONNECTED component=$name")
            disconnect("service_disconnected", releaseBinding = false, notifyClient = true)
            reconnect.schedule()
        }

        override fun onBindingDied(name: ComponentName) {
            onDiagnostic("IMEDIA_BINDING_DIED component=$name")
            disconnect("binding_died", releaseBinding = true, notifyClient = true)
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            reconnect.schedule()
        }

        override fun onNullBinding(name: ComponentName) {
            onDiagnostic("IMEDIA_NULL_BINDING component=$name")
            disconnect("null_binding", releaseBinding = true, notifyClient = false)
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            reconnect.schedule()
        }
    }

    fun start(context: Context) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        if (!gate.claimBinding()) return
        val intent = Intent(SERVICE_ACTION).setComponent(
            ComponentName(SERVICE_PACKAGE, SERVICE_CLASS)
        )
        val accepted = runCatching {
            applicationContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            onDiagnostic("IMEDIA_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        gate.onBindResult(accepted)
        if (!accepted) reconnect.schedule()
        onDiagnostic(
            "IMEDIA_BIND_REQUEST accepted=$accepted component=$SERVICE_PACKAGE/$SERVICE_CLASS"
        )
    }

    fun isStartupReady(): Boolean = synchronized(binderLock) { binder != null && readyBinder === binder }

    fun activeBinder(): IBinder? = synchronized(binderLock) { binder }

    internal fun isPollingActive(): Boolean = synchronized(pollLock) {
        pollJob?.isActive == true
    }

    private fun installBinder(next: IBinder) {
        synchronized(binderLock) {
            unlinkCurrentDeathRecipient()
            val recipient = IBinder.DeathRecipient { onBinderDied(next) }
            binder = next
            deathRecipient = recipient
            runCatching { next.linkToDeath(recipient, 0) }
                .onFailure { error ->
                    onDiagnostic(
                        "IMEDIA_LINK_DEATH_ERROR ${error.javaClass.simpleName}:${error.message}"
                    )
                }
        }
    }

    private fun onBinderDied(deadBinder: IBinder) {
        val wasActive = synchronized(binderLock) {
            if (binder !== deadBinder) return@synchronized false
            binder = null
            readyBinder = null
            deathRecipient = null
            true
        }
        if (!wasActive) return
        onDiagnostic("IMEDIA_BINDER_DIED")
        stopPolling()
        gate.onConnectionLost()
        onBinderLost("binder_died")
        reconnect.schedule()
    }

    private fun disconnect(event: String, releaseBinding: Boolean, notifyClient: Boolean) {
        synchronized(binderLock) {
            unlinkCurrentDeathRecipient()
            binder = null
            readyBinder = null
            deathRecipient = null
        }
        stopPolling()
        if (releaseBinding) gate.onBindingReleased() else gate.onConnectionLost()
        if (notifyClient) onBinderLost(event)
    }

    private fun startPolling() {
        synchronized(pollLock) {
            if (pollJob?.isActive == true) return
            pollJob = scope.launch {
                while (isActive) {
                    val current = activeBinder() ?: break
                    onPoll(current)
                    delay(POLL_INTERVAL_MS)
                }
            }
        }
    }

    private fun stopPolling() {
        val current = synchronized(pollLock) {
            pollJob.also { pollJob = null }
        }
        current?.cancel()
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

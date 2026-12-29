package com.ruben.launcherruby.hardware.canbus.connection

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.hardware.canbus.policy.ConnectionGeneration
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.hardware.jancar.connection.pingBinderBounded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

internal class JancarCanBusConnectionController(
    private val scope: CoroutineScope,
    private val resolveCanBusBinder: (IBinder) -> IBinder?,
    private val onBinderReady: (IBinder, Long) -> Unit,
    private val onConnectionChanged: (Boolean, String) -> Unit,
    private val onDiagnostic: (String) -> Unit,
    private val wakeContext: CoroutineContext = EmptyCoroutineContext,
    private val onBinderResumed: (IBinder, Long, Long) -> Unit = { _, _, _ -> }
) {
    private val binderLock = Any()
    private val generation = ConnectionGeneration()
    private var appContext: Context? = null
    private var bound = false
    private var restartReceiverRegistered = false
    private var binder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null
    private var binderGeneration = 0L
    @Volatile private var powerAwake = true
    private var wakeProbe: Job? = null
    @Volatile internal var powerRevision = 0L
        private set
    private val reconnect: ServiceReconnectController = ServiceReconnectController.onScope(
        scope = scope,
        keepRetryingWhileEnabled = true,
        onScheduled = { delayMs, reason ->
            onDiagnostic("RECONNECT_SCHEDULED reason=${reason ?: "unknown"} delayMs=$delayMs")
        },
        reconnect = { rebind() }
    )

    private val restartReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_CANBUS_SERVICE_START) return
            onDiagnostic("CANBUS_SERVICE_START_BROADCAST received")
            scope.launch { rebind() }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            onDiagnostic("SERVICE_CONNECTED component=$name")
            val setupGeneration = synchronized(binderLock) {
                if (!powerAwake) return
                reconnect.cancelPending()
                generation.next()
            }
            scope.launch {
                runCatching {
                    val resolved = resolveCanBusBinder(service)
                        ?: error("getCanService returned null")
                    if (!generation.isCurrent(setupGeneration)) return@runCatching
                    if (!installBinder(resolved, setupGeneration)) return@runCatching
                    onBinderReady(resolved, setupGeneration)
                    runIfCurrent(setupGeneration) {
                        reconnect.connected()
                        onConnectionChanged(true, "service_connected")
                    }
                }.onFailure { error ->
                    onDiagnostic(
                        "SERVICE_SETUP_ERROR ${error.javaClass.simpleName}:${error.message}"
                    )
                    synchronized(binderLock) {
                        if (generation.isCurrent(setupGeneration)) {
                            invalidateBinder()
                            onConnectionChanged(false, "service_setup_error")
                            scheduleReconnect("setup_error")
                        }
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            onDiagnostic("SERVICE_DISCONNECTED component=$name")
            disconnect("service_disconnected")
        }

        override fun onBindingDied(name: ComponentName) {
            onDiagnostic("BINDING_DIED component=$name")
            disconnect("binding_died")
        }

        override fun onNullBinding(name: ComponentName) {
            onDiagnostic("NULL_BINDING component=$name")
            disconnect("null_binding")
        }
    }

    fun start(context: Context): Unit = synchronized(binderLock) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        registerRestartReceiver(applicationContext)
        bind(applicationContext)
    }

    internal fun setPowerAwake(context: Context, awake: Boolean): Unit = synchronized(binderLock) {
        if (powerAwake == awake) return@synchronized
        powerAwake = awake
        val revision = ++powerRevision
        reconnect.setEnabled(awake)
        wakeProbe?.cancel()
        wakeProbe = null
        if (!awake) {
            if (binder == null) generation.invalidate()
            onConnectionChanged(false, "power_suspended")
            return@synchronized
        }
        reconnect.connected()
        appContext = context.applicationContext
        val service = binder
        val token = binderGeneration
        if (service == null || !generation.isCurrent(token)) {
            rebind()
            return@synchronized
        }
        // shortcut: no verified OEM unregister; retain one healthy listener across STR, revisit with an OEM contract.
        fun isCurrentWake() = powerAwake && powerRevision == revision && binder === service && generation.isCurrent(token)
        wakeProbe = scope.launch(wakeContext) {
            if (!synchronized(binderLock) { isCurrentWake() }) return@launch
            val alive = service.pingBinderBounded()
            val resumed = synchronized(binderLock) {
                if (!isCurrentWake()) return@launch
                if (alive) onConnectionChanged(true, "power_resumed") else rebind()
                alive
            }
            if (resumed) withContext(scope.coroutineContext.minusKey(Job)) {
                if (!synchronized(binderLock) { isCurrentWake() }) return@withContext
                runCatching { onBinderResumed(service, token, revision) }
            }
        }
    }

    fun activeBinder(): IBinder? = synchronized(binderLock) { binder.takeIf { powerAwake } }

    fun activeConnection(): Pair<IBinder, Long>? = synchronized(binderLock) {
        binder?.takeIf { powerAwake && generation.isCurrent(binderGeneration) }?.let { it to binderGeneration }
    }

    fun runIfCurrent(candidate: Long, action: () -> Unit): Boolean = synchronized(binderLock) {
        if (!powerAwake || binder == null || !generation.isCurrent(candidate)) return@synchronized false
        action()
        true
    }

    private fun registerRestartReceiver(context: Context): Unit = synchronized(binderLock) {
        if (restartReceiverRegistered) return@synchronized
        restartReceiverRegistered = runCatching {
            ContextCompat.registerReceiver(
                context,
                restartReceiver,
                IntentFilter(ACTION_CANBUS_SERVICE_START),
                ContextCompat.RECEIVER_EXPORTED
            )
            true
        }.onSuccess {
            onDiagnostic("SERVICE_START_RECEIVER_REGISTERED")
        }.onFailure { error ->
            onDiagnostic(
                "SERVICE_START_RECEIVER_ERROR ${error.javaClass.simpleName}:${error.message}"
            )
        }.getOrDefault(false)
    }

    private fun bind(context: Context): Unit = synchronized(binderLock) {
        if (!powerAwake || bound) return@synchronized
        bound = runCatching {
            val intent = Intent().setComponent(ComponentName(CAN_PACKAGE, CAN_SERVICE_CLASS))
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            onDiagnostic("BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        onDiagnostic("BIND_REQUEST accepted=$bound component=$CAN_PACKAGE/$CAN_SERVICE_CLASS")
        onConnectionChanged(false, if (bound) "binding_requested" else "bind_failed")
        if (!bound) scheduleReconnect("bind_failed")
    }

    private fun rebind(): Unit = synchronized(binderLock) {
        if (!powerAwake) return@synchronized
        val context = appContext ?: return@synchronized
        reconnect.cancelPending()
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
        invalidateBinder()
        onConnectionChanged(false, "service_restart_rebind")
        bind(context)
    }

    internal fun onDeadBinder(deadBinder: IBinder, expectedGeneration: Long) = synchronized(binderLock) {
        if (binder !== deadBinder || !generation.isCurrent(expectedGeneration)) return@synchronized
        onDiagnostic("BINDER_DEAD_OBJECT")
        disconnect("dead_object")
    }

    private fun disconnect(reason: String) = synchronized(binderLock) {
        invalidateBinder()
        onConnectionChanged(false, reason)
        scheduleReconnect(reason)
    }

    private fun installBinder(next: IBinder, currentGeneration: Long): Boolean {
        val recipient = IBinder.DeathRecipient {
            synchronized(binderLock) {
                if (binder !== next || !generation.consumeIfCurrent(currentGeneration)) return@DeathRecipient
                binder = null
                deathRecipient = null
                onDiagnostic("BINDER_DIED")
                onConnectionChanged(false, "binder_died")
                scheduleReconnect("binder_died")
            }
        }
        synchronized(binderLock) {
            if (!powerAwake || !generation.isCurrent(currentGeneration)) return false
            unlinkCurrentDeathRecipient()
            binder = next
            binderGeneration = currentGeneration
            deathRecipient = recipient
        }
        try {
            next.linkToDeath(recipient, 0)
        } catch (error: Exception) {
            synchronized(binderLock) {
                // Keep this generation current so setup failure owns recovery.
                if (generation.isCurrent(currentGeneration)) {
                    binder = null
                    deathRecipient = null
                }
            }
            throw error
        }
        return synchronized(binderLock) {
            if (generation.isCurrent(currentGeneration) && binder === next) true else {
                runCatching { next.unlinkToDeath(recipient, 0) }
                false
            }
        }
    }

    private fun scheduleReconnect(reason: String): Unit = synchronized(binderLock) {
        if (!powerAwake) return@synchronized
        reconnect.schedule(reason)
    }

    private fun invalidateBinder() {
        synchronized(binderLock) {
            generation.invalidate()
            unlinkCurrentDeathRecipient()
            binder = null
            deathRecipient = null
        }
    }

    private fun unlinkCurrentDeathRecipient() {
        val current = binder ?: return
        val recipient = deathRecipient ?: return
        runCatching { current.unlinkToDeath(recipient, 0) }
    }

    private companion object {
        const val CAN_PACKAGE = "com.can.activity"
        const val CAN_SERVICE_CLASS = "com.can.ui.CanPopWind"
        const val ACTION_CANBUS_SERVICE_START = "autoai.intent.action.CANBUS_SERVICE_START"
    }
}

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class JancarCanBusConnectionController(
    private val scope: CoroutineScope,
    private val resolveCanBusBinder: (IBinder) -> IBinder?,
    private val onBinderReady: (IBinder) -> Unit,
    private val onConnectionChanged: (Boolean, String) -> Unit,
    private val onDiagnostic: (String) -> Unit
) {
    private val gate = JancarCanBusConnectionGate()
    private val binderLock = Any()
    private val generation = ConnectionGeneration()
    private var appContext: Context? = null
    private var binder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null

    private val restartReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_CANBUS_SERVICE_START) return
            onDiagnostic("CANBUS_SERVICE_START_BROADCAST received")
            rebind()
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            onDiagnostic("SERVICE_CONNECTED component=$name")
            onConnectionChanged(true, "service_connected")
            scope.launch {
                runCatching {
                    val resolved = resolveCanBusBinder(service)
                        ?: error("getCanService returned null")
                    installBinder(resolved)
                    onBinderReady(resolved)
                }.onFailure { error ->
                    onDiagnostic(
                        "SERVICE_SETUP_ERROR ${error.javaClass.simpleName}:${error.message}"
                    )
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            onDiagnostic("SERVICE_DISCONNECTED component=$name")
            invalidateBinder()
            onConnectionChanged(false, "service_disconnected")
        }

        override fun onBindingDied(name: ComponentName) {
            onDiagnostic("BINDING_DIED component=$name")
            invalidateBinder()
            onConnectionChanged(false, "binding_died")
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            gate.clearBinding()
            appContext?.let(::start)
        }

        override fun onNullBinding(name: ComponentName) {
            onDiagnostic("NULL_BINDING component=$name")
            onConnectionChanged(false, "null_binding")
            appContext?.let { context -> runCatching { context.unbindService(this) } }
            gate.clearBinding()
        }
    }

    fun start(context: Context) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        registerRestartReceiver(applicationContext)
        bind(applicationContext)
    }

    fun activeBinder(): IBinder? = synchronized(binderLock) { binder }

    private fun registerRestartReceiver(context: Context) {
        if (!gate.claimReceiverRegistration()) return
        val registered = runCatching {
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
        gate.onReceiverRegistrationResult(registered)
    }

    private fun bind(context: Context) {
        if (!gate.claimBinding()) return
        val accepted = runCatching {
            val intent = Intent().setComponent(ComponentName(CAN_PACKAGE, CAN_SERVICE_CLASS))
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            onDiagnostic("BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        gate.onBindResult(accepted)
        onDiagnostic("BIND_REQUEST accepted=$accepted component=$CAN_PACKAGE/$CAN_SERVICE_CLASS")
        onConnectionChanged(false, if (accepted) "binding_requested" else "bind_failed")
    }

    private fun rebind() {
        val context = appContext ?: return
        if (gate.clearBinding()) runCatching { context.unbindService(connection) }
        invalidateBinder()
        onConnectionChanged(false, "service_restart_rebind")
        bind(context)
    }

    private fun installBinder(next: IBinder) {
        synchronized(binderLock) {
            unlinkCurrentDeathRecipient()
            val currentGeneration = generation.next()
            val recipient = IBinder.DeathRecipient {
                if (!generation.consumeIfCurrent(currentGeneration)) return@DeathRecipient
                val cleared = synchronized(binderLock) {
                    if (binder !== next) return@synchronized false
                    binder = null
                    deathRecipient = null
                    true
                }
                if (cleared) {
                    onDiagnostic("BINDER_DIED")
                    onConnectionChanged(false, "binder_died")
                }
            }
            binder = next
            deathRecipient = recipient
            try {
                next.linkToDeath(recipient, 0)
            } catch (error: Exception) {
                generation.invalidate()
                binder = null
                deathRecipient = null
                throw error
            }
        }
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

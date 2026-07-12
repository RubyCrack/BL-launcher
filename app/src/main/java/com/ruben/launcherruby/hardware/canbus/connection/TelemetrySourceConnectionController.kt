package com.ruben.launcherruby.hardware.canbus.connection

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.policy.ReceiverRegistrationTransaction
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class TelemetrySourceConnectionController(
    context: Context,
    listener: TelemetrySourceConnectionListener
) {
    companion object {
        private const val TORQUE_ACTION = "org.prowl.torque.DATA_RECEIVED"
        private const val WATCHDOG_INTERVAL_MS = 2_000L
        private val CAN_ACTIONS = arrayOf(
            "com.jancar.canbus.carinfo",
            "com.jancar.carinfo",
            "com.syu.carinfo",
            "android.intent.action.CAR_INFO",
            "com.jancar.canbus.hvacinfo",
            "com.jancar.hvacinfo",
            "com.syu.hvacinfo",
            "com.jancar.canbus.common",
            "com.syu.common_info"
        )
    }

    private val appContext = context.applicationContext
    private val listenerRef = WeakReference(listener)
    private val gate = TelemetryConnectionGate()
    private val lock = Any()
    @Volatile private var activeGeneration = 0L
    private var receiverThread: HandlerThread? = null
    private var receiverHandler: Handler? = null
    private var scope: CoroutineScope? = null
    private var nativeCanJob: Job? = null
    private var carServiceJob: Job? = null
    private var watchdogJob: Job? = null

    val isStarted: Boolean
        get() = gate.isStarted

    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val value = intent ?: return
            if (gate.accepts(activeGeneration)) listenerRef.get()?.onCarIntent(value)
        }
    }

    private val torqueReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val value = intent?.takeIf { it.action == TORQUE_ACTION } ?: return
            if (gate.accepts(activeGeneration)) listenerRef.get()?.onTorqueIntent(value)
        }
    }

    fun start(): Boolean = synchronized(lock) {
        if (gate.isStarted) return@synchronized true
        val generation = checkNotNull(gate.start())
        activeGeneration = generation
        ensureReceiverThread()
        val handler = checkNotNull(receiverHandler)
        val transaction = ReceiverRegistrationTransaction<BroadcastReceiver>()
        try {
            transaction.register(carReceiver) {
                registerReceiver(carReceiver, IntentFilter().apply { CAN_ACTIONS.forEach(::addAction) }, handler)
            }
            transaction.register(torqueReceiver) {
                registerReceiver(torqueReceiver, IntentFilter(TORQUE_ACTION), handler)
            }
        } catch (error: Exception) {
            transaction.rollback(::unregisterReceiver)
            gate.stop()
            stopReceiverThread()
            throw error
        }
        startJobs(generation)
        true
    }

    fun stop() = synchronized(lock) {
        if (!gate.isStarted) return@synchronized
        gate.stop()
        unregisterReceiver(carReceiver)
        unregisterReceiver(torqueReceiver)
        scope?.cancel()
        scope = null
        nativeCanJob = null
        carServiceJob = null
        watchdogJob = null
        stopReceiverThread()
    }

    private fun startJobs(generation: Long) {
        val connectionScope = CoroutineScope(DispatcherProvider.default + SupervisorJob())
        scope = connectionScope
        nativeCanJob = connectionScope.launch {
            JancarCanBusClient.state.collectLatest { state ->
                if (gate.accepts(generation)) listenerRef.get()?.onNativeCanState(state)
            }
        }
        carServiceJob = connectionScope.launch {
            JancarCarServiceClient.state.collectLatest { state ->
                if (gate.accepts(generation)) listenerRef.get()?.onCarServiceState(state)
            }
        }
        watchdogJob = connectionScope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                if (gate.accepts(generation)) listenerRef.get()?.onWatchdogTick(SystemClock.elapsedRealtime())
            }
        }
    }

    private fun ensureReceiverThread() {
        if (receiverThread?.isAlive == true && receiverHandler != null) return
        val thread = HandlerThread("BBirdTelemetryRx").apply { start() }
        receiverThread = thread
        receiverHandler = Handler(thread.looper)
    }

    private fun stopReceiverThread() {
        receiverHandler?.removeCallbacksAndMessages(null)
        receiverHandler = null
        receiverThread?.quitSafely()
        receiverThread = null
    }

    private fun unregisterReceiver(receiver: BroadcastReceiver) {
        runCatching { appContext.unregisterReceiver(receiver) }
    }

    @Suppress("kotlin:S5322")
    private fun registerReceiver(receiver: BroadcastReceiver, filter: IntentFilter, handler: Handler) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(receiver, filter, null, handler)
        }
    }
}

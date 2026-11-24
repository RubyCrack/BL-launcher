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
import com.ruben.launcherruby.hardware.canbus.policy.ConnectionGeneration
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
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
    private val generation = ConnectionGeneration()
    private val lock = Any()
    @Volatile private var started = false
    private var activeReceiver: BroadcastReceiver? = null
    private var receiverThread: HandlerThread? = null
    private var receiverHandler: Handler? = null
    private var scope: CoroutineScope? = null

    val isStarted: Boolean
        get() = started

    private fun isCurrent(token: Long): Boolean = started && generation.isCurrent(token)

    fun start(): Boolean = synchronized(lock) {
        if (started) return@synchronized true
        val token = generation.next()
        started = true
        ensureReceiverThread()
        val handler = checkNotNull(receiverHandler)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val value = intent ?: return
                if (isCurrent(token)) listenerRef.get()?.onCarIntent(value)
            }
        }
        try {
            registerReceiver(receiver, IntentFilter().apply { CAN_ACTIONS.forEach(::addAction) }, handler)
        } catch (error: Exception) {
            started = false
            generation.invalidate()
            stopReceiverThread()
            throw error
        }
        activeReceiver = receiver
        startJobs(token)
        true
    }

    fun stop() = synchronized(lock) {
        if (!started) return@synchronized
        started = false
        generation.invalidate()
        activeReceiver?.let(::unregisterReceiver)
        activeReceiver = null
        scope?.cancel()
        scope = null
        stopReceiverThread()
    }

    private fun startJobs(token: Long) {
        val connectionScope = CoroutineScope(DispatcherProvider.computation + SupervisorJob())
        scope = connectionScope
        connectionScope.launch {
            JancarCanBusClient.state.collectLatest { state ->
                if (isCurrent(token)) listenerRef.get()?.onNativeCanState(state)
            }
        }
        connectionScope.launch {
            JancarCarServiceClient.state.collectLatest { state ->
                if (isCurrent(token)) listenerRef.get()?.onCarServiceState(state)
            }
        }
        connectionScope.launch {
            while (isActive) {
                delay(WATCHDOG_INTERVAL_MS)
                if (isCurrent(token)) listenerRef.get()?.onWatchdogTick(SystemClock.elapsedRealtime())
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

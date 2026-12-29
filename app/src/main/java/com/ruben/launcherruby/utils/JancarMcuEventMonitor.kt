package com.ruben.launcherruby.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet

data class McuState(
    val reverseActive: Boolean = false,
    val accActive: Boolean = true,
    val brakeActive: Boolean = false,
    val zlinkPowerOn: Boolean = false,
    val lastKeyEventType: Int = -1,
    val lastKeyEventCode: Int = -1,
    val lastQuickBootAction: String = "",
    val powerAwake: Boolean = accActive,
    // Retire delayed work even when StateFlow conflates a complete OFF/ON cycle.
    val powerRevision: Long = 0L
)

internal data class McuIntentUpdate(
    val state: McuState,
    val diagnosticEvent: String? = null
)

object JancarMcuEventMonitor {
    private const val TAG = "JancarMcuEventMonitor"
    internal const val MAX_EXTRA_ENTRIES = 8
    private const val MAX_LOG_LINES = 20
    private const val MAX_LOG_LINE_LENGTH = 512
    private const val MAX_CAN_STRING_LENGTH = 32

    private val _state = MutableStateFlow(McuState())
    val state: StateFlow<McuState> = _state.asStateFlow()

    @Volatile private var initialized = false
    @Volatile private var onPowerChanged: (Boolean) -> Unit = {}
    private var registeredContext: Context? = null
    private var handlerThread: HandlerThread? = null

    private val logLines = java.util.ArrayDeque<String>()

    fun getRawLog(): String = synchronized(logLines) {
        logLines.joinToString("\n")
    }

    private const val ACTION_BACKCAR_STARTED = "android.backcar.action.STARTED"
    private const val ACTION_BACKCAR_FINISH = "android.backcar.action.FINISH"
    private const val ACTION_ACC = "com.jancar.services.action.acc"
    private const val ACTION_BRAKE = "com.jancar.services.action.brake"
    private const val ACTION_KEY_EVENT = "com.jancar.services.action.key.event"
    private const val ACTION_ZLINK_POWER_ON = "com.zjinnova.zlink.action.POWER_ON"
    private const val ACTION_ZLINK_POWER_OFF = "com.zjinnova.zlink.action.POWER_OFF"
    private const val ACTION_AUTOCHIPS_CAN = "com.percherry.roundadas.LOOK_AROUND_360_CAN"
    private const val ACTION_QB_POWER_OFF = "autochips.intent.action.QB_POWEROFF"
    private const val ACTION_QB_POWER_ON = "autochips.intent.action.QB_POWERON"
    private const val ACTION_QB_KILL_BGAPPS = "autochips.intent.action.KILL_BGAPPS"
    private const val ACTION_QB_RESUME_APPS = "autochips.intent.action.RESUME_APPS"
    private const val ACTION_QB_TEST_APPS = "autochips.intent.action.TEST_APPS"
    private const val ACTION_QB_SCREEN_OFF = "autochips.intent.action.SCREEN_OFF"

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val action = intent.action ?: return

            var diagnosticEvent: String? = null
            var previous: McuState? = null
            val current = try {
                _state.updateAndGet { state ->
                    previous = state
                    reduceMcuIntent(state, intent).also { diagnosticEvent = it.diagnosticEvent }.state
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, "Ignoring malformed MCU broadcast action=$action", e)
                return
            }

            val acceptingDiagnostics = CanBusDiagnosticLogger.isAcceptingEvents
            val debugLoggable = Log.isLoggable(TAG, Log.DEBUG)
            if (acceptingDiagnostics || debugLoggable) {
                val extrasDump = dumpExtrasSafely(intent)
                val detail = diagnosticEvent?.let { "$it | extras: $extrasDump" } ?: "extras: $extrasDump"
                val logLine = "[${System.currentTimeMillis()}] $action | $detail".take(MAX_LOG_LINE_LENGTH)
                if (debugLoggable) {
                    Log.d(TAG, logLine)
                }
                if (acceptingDiagnostics) {
                    diagnosticEvent?.let(CanBusDiagnosticLogger::log)
                    synchronized(logLines) {
                        logLines.addLast(logLine)
                        if (logLines.size > MAX_LOG_LINES) logLines.removeFirst()
                    }
                }
            }

            // Process-owned: Home may be stopped behind another app during ACC/QuickBoot.
            if (previous != null && previous.powerAwake != current.powerAwake) {
                onPowerChanged(current.powerAwake)
            }
        }
    }

    internal fun reduceMcuIntent(current: McuState, intent: Intent): McuIntentUpdate {
        val action = intent.action ?: return McuIntentUpdate(current)
        return when (action) {
            ACTION_BACKCAR_STARTED ->
                McuIntentUpdate(current.copy(reverseActive = true), "MCU_REVERSE active=true")
            ACTION_BACKCAR_FINISH ->
                McuIntentUpdate(current.copy(reverseActive = false), "MCU_REVERSE active=false")
            ACTION_ACC -> {
                val awake = getAccState(intent) ?: return McuIntentUpdate(current)
                McuIntentUpdate(
                    state = applyPowerSignal(current.copy(accActive = awake), awake),
                    diagnosticEvent = "MCU_ACC active=$awake"
                )
            }
            ACTION_BRAKE -> {
                val active = getBrakeState(intent) ?: return McuIntentUpdate(current)
                McuIntentUpdate(current.copy(brakeActive = active), "MCU_BRAKE active=$active")
            }
            ACTION_KEY_EVENT -> {
                val extras = safeExtras(intent) ?: return McuIntentUpdate(current)
                // FIX-AUDIT-2: la extracción real de la radio usa `keycode`; `key_event_id` es solo
                // una variante. Sin el fallback, lastKeyEventCode quedaba en -1 y se perdían los botones.
                val type = readIntExtraSafely(extras, "key_event_type", "keytype")
                val code = readIntExtraSafely(extras, "keycode", "key_event_id")
                McuIntentUpdate(
                    state = current.copy(lastKeyEventType = type, lastKeyEventCode = code),
                    diagnosticEvent = "MCU_KEY type=$type code=$code name=${keyName(code)}"
                )
            }
            ACTION_ZLINK_POWER_ON ->
                McuIntentUpdate(current.copy(zlinkPowerOn = true), "MCU_ZLINK_POWER active=true")
            ACTION_ZLINK_POWER_OFF ->
                McuIntentUpdate(current.copy(zlinkPowerOn = false), "MCU_ZLINK_POWER active=false")
            ACTION_AUTOCHIPS_CAN -> {
                val extras = safeExtras(intent) ?: return McuIntentUpdate(current)
                val power = readStringExtraSafely(extras, EXTRA_POWER)
                val gearBox = readStringExtraSafely(extras, EXTRA_GEAR_BOX)
                val light = readStringExtraSafely(extras, EXTRA_LIGHT)
                val speed = readStringExtraSafely(extras, EXTRA_SPEED)
                val steering = readStringExtraSafely(extras, EXTRA_STEERING_WHEEL)
                McuIntentUpdate(
                    state = current,
                    diagnosticEvent = "CEM_CAN power=$power gearBox=$gearBox light=$light speed=$speed steering=$steering"
                )
            }
            else -> quickBootDiagnosticName(action)?.let { qbName ->
                val diagnostic = current.copy(lastQuickBootAction = qbName)
                val nextState = when (action) {
                    ACTION_QB_POWER_OFF -> applyPowerSignal(diagnostic, false)
                    ACTION_QB_POWER_ON -> applyPowerSignal(diagnostic, true)
                    else -> diagnostic
                }
                McuIntentUpdate(nextState, qbName)
            } ?: McuIntentUpdate(current)
        }
    }

    internal fun applyPowerSignal(state: McuState, awake: Boolean): McuState {
        if (state.powerAwake == awake) return state
        return state.copy(
            powerAwake = awake,
            powerRevision = state.powerRevision + if (awake) 0 else 1
        )
    }

    internal fun compactExtras(extras: Map<String, String?>, totalEntries: Int = extras.size): String {
        if (extras.isEmpty()) return "no_extras"
        val visible = extras.entries.take(MAX_EXTRA_ENTRIES).joinToString(", ") { (key, value) ->
            val len = value?.length ?: 0
            if (len == 0) "$key=empty" else "$key=<redacted:$len>"
        }
        val omitted = totalEntries - extras.size.coerceAtMost(MAX_EXTRA_ENTRIES)
        return if (omitted > 0) "$visible, +${omitted}_more" else visible
    }

    private fun dumpExtrasSafely(intent: Intent): String {
        @Suppress("DEPRECATION")
        return try {
            val extras = intent.extras ?: return "no_extras"
            val keys = extras.keySet()
            val values = LinkedHashMap<String, String?>(MAX_EXTRA_ENTRIES)
            for (key in keys) {
                if (values.size == MAX_EXTRA_ENTRIES) break
                values[key] = runCatching { extras.get(key)?.toString() }.getOrNull()
            }
            compactExtras(values, totalEntries = keys.size)
        } catch (_: Exception) {
            "error_reading_extras"
        }
    }

    private fun safeExtras(intent: Intent): Bundle? = try {
        intent.extras?.also { it.containsKey("") }
    } catch (_: RuntimeException) {
        // Older Android versions can throw plain RuntimeException / BadParcelableException when decoding extras.
        null
    }

    @Suppress("DEPRECATION")
    private fun readBooleanOrBitExtra(intent: Intent, key: String): Boolean? {
        val value = try {
            safeExtras(intent)?.get(key)
        } catch (_: RuntimeException) {
            return null
        }
        return when (value) {
            is Boolean -> value
            is Int -> if (value in 0..1) value == 1 else null
            else -> null
        }
    }

    private fun readIntExtraSafely(extras: Bundle, primaryKey: String, fallbackKey: String): Int = try {
        when {
            extras.containsKey(primaryKey) -> extras.getInt(primaryKey, -1)
            extras.containsKey(fallbackKey) -> extras.getInt(fallbackKey, -1)
            else -> -1
        }
    } catch (_: RuntimeException) {
        -1
    }

    private fun readStringExtraSafely(extras: Bundle, key: String): String = try {
        val raw = extras.getString(key).orEmpty()
        val out = StringBuilder(MAX_CAN_STRING_LENGTH)
        for (i in 0 until raw.length) {
            val ch = raw[i]
            val normalized = if (ch < ' ' || ch.code == 0x7F) ' ' else ch
            if (out.isEmpty() && normalized == ' ') continue
            out.append(normalized)
            if (out.length == MAX_CAN_STRING_LENGTH) break
        }
        var end = out.length
        while (end > 0 && out[end - 1] == ' ') end--
        if (end == 0) "--" else out.substring(0, end)
    } catch (_: RuntimeException) {
        "--"
    }

    private fun getAccState(intent: Intent): Boolean? = readBooleanOrBitExtra(intent, "acc")

    private fun getBrakeState(intent: Intent): Boolean? = readBooleanOrBitExtra(intent, "brake")

    fun start(context: Context, onPowerChanged: ((Boolean) -> Unit)? = null) {
        val appContext = context.applicationContext ?: context
        synchronized(this) {
            if (onPowerChanged != null) this.onPowerChanged = onPowerChanged
            if (initialized) return
            val filter = IntentFilter().apply {
                addAction(ACTION_BACKCAR_STARTED)
                addAction(ACTION_BACKCAR_FINISH)
                addAction(ACTION_ACC)
                addAction(ACTION_BRAKE)
                addAction(ACTION_KEY_EVENT)
                addAction(ACTION_ZLINK_POWER_ON)
                addAction(ACTION_ZLINK_POWER_OFF)
                addAction(ACTION_AUTOCHIPS_CAN)
                addAction(ACTION_QB_POWER_OFF)
                addAction(ACTION_QB_POWER_ON)
                addAction(ACTION_QB_KILL_BGAPPS)
                addAction(ACTION_QB_RESUME_APPS)
                addAction(ACTION_QB_TEST_APPS)
                addAction(ACTION_QB_SCREEN_OFF)
                // QuickBootReceiver.onReceive() checks Android's standard SCREEN_OFF action.
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            val thread = HandlerThread("JancarMcuEventMonitor").apply { start() }
            val handler = Handler(thread.looper)
            try {
                // Trust boundary: Jancar/Autochips OEM head-unit broadcasts are unpermissioned on Android 9.
                ContextCompat.registerReceiver(
                    appContext,
                    receiver,
                    filter,
                    null,
                    handler,
                    ContextCompat.RECEIVER_EXPORTED
                )
                registeredContext = appContext
                handlerThread = thread
                initialized = true
                Log.i(TAG, "JancarMcuEventMonitor started and listening to global MCU intents")
            } catch (e: Exception) {
                thread.quitSafely()
                initialized = false
                Log.e(TAG, "Error registering JancarMcuEventMonitor", e)
            }
        }
    }

    fun stop(context: Context? = null) {
        val threadToQuit: HandlerThread?
        synchronized(this) {
            onPowerChanged = {}
            if (!initialized) return
            initialized = false
            val ctxToUnregister = context?.applicationContext ?: context ?: registeredContext
            registeredContext = null
            threadToQuit = handlerThread
            handlerThread = null
            // Unregister under lock so a concurrent start() cannot lose its newly registered receiver.
            ctxToUnregister?.let { runCatching { it.unregisterReceiver(receiver) } }
        }
        threadToQuit?.quitSafely()
    }

    private fun keyName(code: Int): String =
        if (code >= 0) {
            runCatching { KeyEvent.keyCodeToString(code) }.getOrNull()?.ifBlank { null } ?: "KEYCODE_$code"
        } else "--"

    fun quickBootDiagnosticName(action: String): String? = when (action) {
        ACTION_QB_POWER_OFF -> "QUICKBOOT_POWER_OFF"
        ACTION_QB_POWER_ON -> "QUICKBOOT_POWER_ON"
        ACTION_QB_KILL_BGAPPS -> "QUICKBOOT_KILL_BGAPPS"
        ACTION_QB_RESUME_APPS -> "QUICKBOOT_RESUME_APPS"
        ACTION_QB_TEST_APPS -> "QUICKBOOT_TEST_APPS"
        ACTION_QB_SCREEN_OFF, Intent.ACTION_SCREEN_OFF -> "QUICKBOOT_SCREEN_OFF"
        else -> null
    }

    private const val EXTRA_POWER = "power"
    private const val EXTRA_GEAR_BOX = "gear_box"
    private const val EXTRA_LIGHT = "light"
    private const val EXTRA_SPEED = "speed"
    private const val EXTRA_STEERING_WHEEL = "steering_wheel"
}

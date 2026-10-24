package com.ruben.launcherruby.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import android.view.KeyEvent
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

object JancarMcuEventMonitor {
    private const val TAG = "JancarMcuEventMonitor"

    private val _state = MutableStateFlow(McuState())
    val state: StateFlow<McuState> = _state.asStateFlow()

    private var initialized = false
    private var onPowerChanged: (Boolean) -> Unit = {}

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

            val extrasDump = dumpExtrasSafely(intent)

            val logLine = "[${System.currentTimeMillis()}] $action | extras: $extrasDump"
            Log.d(TAG, logLine)
            logStructuredMcuEvent(action, intent)
            logAutochipsCanIfPresent(action, intent)

            synchronized(logLines) {
                logLines.addLast(logLine)
                if (logLines.size > 20) logLines.removeFirst()
            }

            val previous = _state.value
            val current = _state.updateAndGet { current ->
                handleStateUpdate(current, action, intent)
            }
            // Process-owned: Home may be stopped behind another app during ACC/QuickBoot.
            if (previous.powerAwake != current.powerAwake) {
                if (!current.powerAwake) {
                    com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger.flushNow()
                }
                onPowerChanged(current.powerAwake)
            }
        }
    }

    private fun dumpExtrasSafely(intent: Intent): String {
        @Suppress("DEPRECATION")
        return try {
            val extras = intent.extras ?: return "no_extras"
            val keys = extras.keySet()
            val values = LinkedHashMap<String, String?>(McuBroadcastPolicy.MAX_EXTRA_ENTRIES)
            for (key in keys) {
                if (values.size == McuBroadcastPolicy.MAX_EXTRA_ENTRIES) break
                values[key] = runCatching { extras.get(key)?.toString() }.getOrNull()
            }
            McuBroadcastPolicy.compactExtras(values, totalEntries = keys.size)
        } catch (e: Exception) {
            "error_reading_extras"
        }
    }

    private fun handleStateUpdate(current: McuState, action: String, intent: Intent): McuState {
        return when (action) {
            ACTION_BACKCAR_STARTED -> current.copy(reverseActive = true)
            ACTION_BACKCAR_FINISH -> current.copy(reverseActive = false)
            ACTION_ACC -> {
                val awake = getAccState(intent)
                McuBroadcastPolicy.applyPowerSignal(current.copy(accActive = awake), awake)
            }
            ACTION_BRAKE -> current.copy(brakeActive = getBrakeState(intent))
            ACTION_KEY_EVENT -> handleKeyEvent(current, intent)
            ACTION_ZLINK_POWER_ON -> current.copy(zlinkPowerOn = true)
            ACTION_ZLINK_POWER_OFF -> current.copy(zlinkPowerOn = false)
            else -> quickBootDiagnosticName(action)?.let {
                val diagnostic = current.copy(lastQuickBootAction = it)
                when (action) {
                    ACTION_QB_POWER_OFF -> McuBroadcastPolicy.applyPowerSignal(diagnostic, false)
                    ACTION_QB_POWER_ON -> McuBroadcastPolicy.applyPowerSignal(diagnostic, true)
                    else -> diagnostic
                }
            } ?: current
        }
    }

    private fun getAccState(intent: Intent): Boolean {
        // Normally ACC is an int or boolean, we just log it for now but we can try to guess
        val accState = intent.getIntExtra("acc", -1)
        return if (accState != -1) accState == 1 else intent.getBooleanExtra("acc", true)
    }

    private fun getBrakeState(intent: Intent): Boolean {
        val brakeState = intent.getIntExtra("brake", -1)
        return if (brakeState != -1) brakeState == 1 else intent.getBooleanExtra("brake", false)
    }

    private fun handleKeyEvent(current: McuState, intent: Intent): McuState {
        // FIX-AUDIT-2: la extracción real de la radio usa `keycode`;
        // `key_event_id` es solo una variante. Sin el fallback,
        // lastKeyEventCode quedaba siempre en -1 y se perdían los
        // botones del volante/físicos. Sigue siendo diagnóstico pasivo:
        // se capturan los códigos, no se asignan acciones todavía.
        val type = if (intent.hasExtra("key_event_type")) {
            intent.getIntExtra("key_event_type", -1)
        } else {
            intent.getIntExtra("keytype", -1)
        }
        val code = if (intent.hasExtra("keycode")) {
            intent.getIntExtra("keycode", -1)
        } else {
            intent.getIntExtra("key_event_id", -1)
        }
        return current.copy(lastKeyEventType = type, lastKeyEventCode = code)
    }

    private fun logStructuredMcuEvent(action: String, intent: Intent) {
        when (action) {
            ACTION_BACKCAR_STARTED -> logDiagnostic("MCU_REVERSE active=true")
            ACTION_BACKCAR_FINISH -> logDiagnostic("MCU_REVERSE active=false")
            ACTION_ACC -> logDiagnostic("MCU_ACC active=${getAccState(intent)}")
            ACTION_BRAKE -> logDiagnostic("MCU_BRAKE active=${getBrakeState(intent)}")
            ACTION_KEY_EVENT -> logKeyEvent(intent)
            ACTION_ZLINK_POWER_ON -> logDiagnostic("MCU_ZLINK_POWER active=true")
            ACTION_ZLINK_POWER_OFF -> logDiagnostic("MCU_ZLINK_POWER active=false")
            else -> quickBootDiagnosticName(action)?.let { logDiagnostic(it) }
        }
    }

    private fun logKeyEvent(intent: Intent) {
        val type = if (intent.hasExtra("key_event_type")) {
            intent.getIntExtra("key_event_type", -1)
        } else {
            intent.getIntExtra("keytype", -1)
        }
        val code = if (intent.hasExtra("keycode")) {
            intent.getIntExtra("keycode", -1)
        } else {
            intent.getIntExtra("key_event_id", -1)
        }
        logDiagnostic("MCU_KEY type=$type code=$code name=${keyName(code)}")
    }

    fun start(context: Context, onPowerChanged: (Boolean) -> Unit = {}) {
        synchronized(this) {
            if (initialized) return
            this.onPowerChanged = onPowerChanged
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
            }

            try {
                androidx.core.content.ContextCompat.registerReceiver(
                    context.applicationContext,
                    receiver,
                    filter,
                    androidx.core.content.ContextCompat.RECEIVER_EXPORTED
                )
                initialized = McuBroadcastPolicy.shouldMarkRegistered(true)
                Log.i(TAG, "JancarMcuEventMonitor started and listening to global MCU intents")
            } catch (e: Exception) {
                initialized = McuBroadcastPolicy.shouldMarkRegistered(false)
                Log.e(TAG, "Error registering JancarMcuEventMonitor", e)
            }
        }
    }

    private fun logAutochipsCanIfPresent(action: String, intent: Intent) {
        if (action != ACTION_AUTOCHIPS_CAN) return
        val power = intent.getStringExtra(EXTRA_POWER).orEmpty()
        val gearBox = intent.getStringExtra(EXTRA_GEAR_BOX).orEmpty()
        val light = intent.getStringExtra(EXTRA_LIGHT).orEmpty()
        val speed = intent.getStringExtra(EXTRA_SPEED).orEmpty()
        val steering = intent.getStringExtra(EXTRA_STEERING_WHEEL).orEmpty()
        com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger.log(
            "CEM_CAN power=${power.ifBlank { "--" }} " +
                "gearBox=${gearBox.ifBlank { "--" }} " +
                "light=${light.ifBlank { "--" }} " +
                "speed=${speed.ifBlank { "--" }} " +
                "steering=${steering.ifBlank { "--" }}"
        )
    }

    private fun keyName(code: Int): String =
        if (code >= 0) KeyEvent.keyCodeToString(code).ifBlank { "KEYCODE_$code" } else "--"

    fun quickBootDiagnosticName(action: String): String? = when (action) {
        ACTION_QB_POWER_OFF -> "QUICKBOOT_POWER_OFF"
        ACTION_QB_POWER_ON -> "QUICKBOOT_POWER_ON"
        ACTION_QB_KILL_BGAPPS -> "QUICKBOOT_KILL_BGAPPS"
        ACTION_QB_RESUME_APPS -> "QUICKBOOT_RESUME_APPS"
        ACTION_QB_TEST_APPS -> "QUICKBOOT_TEST_APPS"
        ACTION_QB_SCREEN_OFF -> "QUICKBOOT_SCREEN_OFF"
        else -> null
    }

    private fun logDiagnostic(message: String) {
        com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger.log(message)
    }

    private const val EXTRA_POWER = "power"
    private const val EXTRA_GEAR_BOX = "gear_box"
    private const val EXTRA_LIGHT = "light"
    private const val EXTRA_SPEED = "speed"
    private const val EXTRA_STEERING_WHEEL = "steering_wheel"
}

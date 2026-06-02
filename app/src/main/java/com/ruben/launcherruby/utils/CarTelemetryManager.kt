package com.ruben.launcherruby.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import com.ruben.launcherruby.utils.DispatcherProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * CarTelemetryManager v4.0 — BlackBird Launcher
 * 
 * Gestiona múltiples fuentes de datos:
 * 1. CANbus nativo (Jancar/SYU)
 * 2. OBD-II vía Torque Pro (Broadcast API)
 */
class CarTelemetryManager(context: Context) {

    private val appContext: Context = context.applicationContext

    sealed class Dato<out T> {
        object Desconocido : Dato<Nothing>()
        data class Valor<T>(val v: T) : Dato<T>()
    }

    data class CarState(
        val lucesEncendidas:     Dato<Boolean> = Dato.Desconocido,
        val lucesLargasActivas:  Dato<Boolean> = Dato.Desconocido,
        val frenoActivo:         Dato<Boolean> = Dato.Desconocido,
        val temperaturaExterior: Dato<Int>     = Dato.Desconocido,
        val puertaAbierta:       Dato<Boolean> = Dato.Desconocido,
        val rpm:                 Int           = 0,
        val velocidad:           Int           = 0,
        val canRpm:              Dato<Int>     = Dato.Desconocido,
        val obdRpm:              Dato<Int>     = Dato.Desconocido,
        val canSpeed:            Dato<Int>     = Dato.Desconocido,
        val obdSpeed:            Dato<Int>     = Dato.Desconocido,
        val canTimedOut:         Boolean       = true,
        val obdTimedOut:         Boolean       = true,
        val lastCanEventMs:      Long          = 0L,
        val lastObdEventMs:      Long          = 0L,
        val tempHvacConductor:   Dato<Float>   = Dato.Desconocido,
        val timeout:             Boolean       = false,

        // ── Datos OBD-II / Torque (v4.0) ──────────────────────────────────
        val turboBoost:          Dato<Float>   = Dato.Desconocido,
        val engineLoad:          Dato<Float>   = Dato.Desconocido,
        val coolantTemp:         Dato<Int>     = Dato.Desconocido,
        val batteryVoltage:      Dato<Float>   = Dato.Desconocido
    )

    private val _state = MutableStateFlow(CarState())
    val state: StateFlow<CarState> = _state.asStateFlow()

    private var scope = CoroutineScope(DispatcherProvider.default + SupervisorJob())
    private var receptorRegistrado = false
    private val receiverLock = Any()
    private val stateLock = Any()
    private var pendingState: CarState? = null
    private var emitJob: Job? = null

    @Volatile private var lastCanEventMs: Long = 0L
    @Volatile private var lastObdEventMs: Long = 0L

    private val MODO_BUSQUEDA = false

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

    /** Acciones de Torque Pro (v4.0) */
    private val TORQUE_ACTION = "org.prowl.torque.DATA_RECEIVED"
    private val TORQUE_PID_RPM         = "ff100c"
    private val TORQUE_PID_SPEED       = "ff100d"
    private val TORQUE_PID_COOLANT     = "ff1005"
    private val TORQUE_PID_LOAD        = "ff1004"
    private val TORQUE_PID_BOOST       = "ff1102"
    private val TORQUE_PID_VOLTAGE     = "ff1042"
    private val EMIT_FRAME_MS = 40L
    private val SOURCE_TIMEOUT_MS = 10_000L

    private fun currentState(): CarState =
        synchronized(stateLock) { pendingState ?: _state.value }

    private fun emitCoalesced(newState: CarState) {
        synchronized(stateLock) {
            pendingState = newState
            if (emitJob?.isActive == true) return
            emitJob = scope.launch {
                delay(EMIT_FRAME_MS)
                val next = synchronized(stateLock) {
                    pendingState.also { pendingState = null }
                } ?: return@launch
                if (_state.value != next) _state.value = next
            }
        }
    }

    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (MODO_BUSQUEDA) snifferDump(action, intent.extras)
            when {
                action.contains("hvac", ignoreCase = true) -> procesarHvac(intent)
                else -> procesarCarinfo(intent)
            }
        }
    }

    private val torqueReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == TORQUE_ACTION) procesarTorque(intent)
        }
    }

    private fun snifferDump(action: String, extras: Bundle?) {
        val sb = StringBuilder().appendLine("════ ACTION: $action ════")
        if (extras == null || extras.isEmpty) sb.appendLine("  (vacío)")
        else extras.keySet().forEach { k ->
            val v = valorExtraParaDump(extras, k)
            sb.appendLine("  [${v?.javaClass?.simpleName}]\t$k\t= $v")
        }
        Log.d("BBird_Sniffer", sb.toString())
    }

    private fun valorExtraParaDump(extras: Bundle, key: String): Any? {
        extras.getString(key)?.let { return it }
        extras.getStringArray(key)?.let { return it.contentToString() }
        extras.getIntArray(key)?.let { return it.contentToString() }
        extras.getFloatArray(key)?.let { return it.contentToString() }
        extras.getLongArray(key)?.let { return it.contentToString() }
        extras.getBooleanArray(key)?.let { return it.contentToString() }
        extras.getByteArray(key)?.let { return it.contentToString() }

        val intValue = extras.getInt(key, Int.MIN_VALUE)
        if (intValue != Int.MIN_VALUE) return intValue
        val floatValue = extras.getFloat(key, Float.NaN)
        if (!floatValue.isNaN()) return floatValue
        val longValue = extras.getLong(key, Long.MIN_VALUE)
        if (longValue != Long.MIN_VALUE) return longValue
        return extras.getBoolean(key, false).takeIf { it }
    }

    @Suppress("DEPRECATION")
    private fun Intent.safeFloatExtra(key: String): Float? {
        if (!hasExtra(key)) return null
        val raw = runCatching { extras?.get(key) }.getOrNull() ?: return null
        val value = when (raw) {
            is Float -> raw
            is Double -> raw.toFloat()
            is Int -> raw.toFloat()
            is Long -> raw.toFloat()
            is Short -> raw.toFloat()
            is Byte -> raw.toFloat()
            is String -> raw.trim().replace(',', '.').toFloatOrNull()
            else -> null
        } ?: return null
        return value.takeIf { it.isFinite() }
    }

    private fun Intent.safeIntExtra(key: String): Int? =
        safeFloatExtra(key)?.toInt()

    @Suppress("DEPRECATION")
    private fun Intent.safeBooleanExtra(key: String): Boolean? {
        if (!hasExtra(key)) return null
        val raw = runCatching { extras?.get(key) }.getOrNull() ?: return null
        return when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> when (raw.trim().lowercase()) {
                "1", "true", "on", "yes" -> true
                "0", "false", "off", "no" -> false
                else -> null
            }
            else -> null
        }
    }

    private fun extraerVelocidad(intent: Intent, fallback: Dato<Int>): Dato<Int> {
        return when {
            intent.hasExtra("speed") -> intent.safeIntExtra("speed")?.let { Dato.Valor(it) } ?: fallback
            intent.hasExtra("vehicle_speed") -> intent.safeIntExtra("vehicle_speed")?.let { Dato.Valor(it) } ?: fallback
            intent.hasExtra("car_speed") -> intent.safeIntExtra("car_speed")?.let { Dato.Valor(it) } ?: fallback
            intent.hasExtra("speedFloat") -> intent.safeIntExtra("speedFloat")?.let { Dato.Valor(it) } ?: fallback
            else -> fallback
        }
    }

    private fun extraerRpm(intent: Intent, fallback: Dato<Int>): Dato<Int> {
        return when {
            intent.hasExtra("rpm") -> intent.safeIntExtra("rpm")?.let { Dato.Valor(it) } ?: fallback
            intent.hasExtra("engine_rpm") -> intent.safeIntExtra("engine_rpm")?.let { Dato.Valor(it) } ?: fallback
            intent.hasExtra("engineRpm") -> intent.safeIntExtra("engineRpm")?.let { Dato.Valor(it) } ?: fallback
            else -> fallback
        }
    }

    private fun extraerLucesCortas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("light_near") -> intent.safeBooleanExtra("light_near")?.let { Dato.Valor(it) } ?: fallback
            intent.hasExtra("headlight") -> intent.safeBooleanExtra("headlight")?.let { Dato.Valor(it) } ?: fallback
            else -> fallback
        }
    }

    private fun extraerLucesLargas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("light_far") -> intent.safeBooleanExtra("light_far")?.let { Dato.Valor(it) } ?: fallback
            intent.hasExtra("highBeam") -> intent.safeBooleanExtra("highBeam")?.let { Dato.Valor(it) } ?: fallback
            else -> fallback
        }
    }

    private fun extraerFreno(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("brake") -> intent.safeBooleanExtra("brake")?.let { Dato.Valor(it) } ?: fallback
            intent.hasExtra("brakeLight") -> intent.safeBooleanExtra("brakeLight")?.let { Dato.Valor(it) } ?: fallback
            else -> fallback
        }
    }

    private fun extraerPuertas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("door") -> intent.safeBooleanExtra("door")?.let { Dato.Valor(it) } ?: fallback
            intent.hasExtra("door_all") -> intent.safeBooleanExtra("door_all")?.let { Dato.Valor(it) } ?: fallback
            else -> fallback
        }
    }

    private val TEMP_CENTINELA = Int.MIN_VALUE.toFloat()

    private fun extraerTemperaturaExterior(intent: Intent, fallback: Dato<Int>): Dato<Int> {
        val raw: Float? = when {
            intent.hasExtra("out_temp") -> intent.safeFloatExtra("out_temp")
            intent.hasExtra("exterior_temp") -> intent.safeFloatExtra("exterior_temp")
            else -> null
        }
        return if (raw == null || raw <= -500f) fallback else Dato.Valor(raw.toInt())
    }

    private fun extraerTempHvacConductor(intent: Intent, fallback: Dato<Float>): Dato<Float> {
        val raw: Float? = when {
            intent.hasExtra("driver_temp") -> intent.safeFloatExtra("driver_temp")
            intent.hasExtra("hvac_temp_l") -> intent.safeFloatExtra("hvac_temp_l")
            else -> null
        }
        return if (raw == null || raw <= -500f) fallback else Dato.Valor(raw)
    }

    private fun resolverPrioridades(state: CarState): CarState {
        val resolvedRpm =
            state.canRpm.takeUnless { state.canTimedOut }?.valorOrNull()
                ?: state.obdRpm.takeUnless { state.obdTimedOut }?.valorOrNull()
                ?: 0
        val resolvedSpeed =
            state.obdSpeed.takeUnless { state.obdTimedOut }?.valorOrNull()
                ?: state.canSpeed.takeUnless { state.canTimedOut }?.valorOrNull()
                ?: 0
        return state.copy(
            rpm = resolvedRpm,
            velocidad = resolvedSpeed,
            timeout = state.canTimedOut && state.obdTimedOut
        )
    }

    private fun Dato<Int>.valorOrNull(): Int? =
        (this as? Dato.Valor)?.v

    private fun procesarCarinfo(intent: Intent) {
        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        lastCanEventMs = now
        val new = resolverPrioridades(old.copy(
            canSpeed = extraerVelocidad(intent, old.canSpeed),
            canRpm = extraerRpm(intent, old.canRpm),
            lucesEncendidas = extraerLucesCortas(intent, old.lucesEncendidas),
            lucesLargasActivas = extraerLucesLargas(intent, old.lucesLargasActivas),
            frenoActivo = extraerFreno(intent, old.frenoActivo),
            puertaAbierta = extraerPuertas(intent, old.puertaAbierta),
            temperaturaExterior = extraerTemperaturaExterior(intent, old.temperaturaExterior),
            canTimedOut = false,
            lastCanEventMs = now
        ))
        if (new != old) emitCoalesced(new)
    }

    private fun procesarHvac(intent: Intent) {
        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        lastCanEventMs = now
        val new = resolverPrioridades(old.copy(
            temperaturaExterior = extraerTemperaturaExterior(intent, old.temperaturaExterior),
            tempHvacConductor = extraerTempHvacConductor(intent, old.tempHvacConductor),
            canTimedOut = false,
            lastCanEventMs = now
        ))
        if (new != old) emitCoalesced(new)
    }

    private fun procesarTorque(intent: Intent) {
        val keys = intent.getStringArrayExtra("keys") ?: return
        val values = intent.getFloatArrayExtra("values") ?: return
        val count = minOf(keys.size, values.size)
        if (count == 0) return
        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        var new = old.copy(obdTimedOut = false, lastObdEventMs = now)
        for (i in 0 until count) {
            val key = keys[i]
            val v = values[i]
            if (!v.isFinite()) continue
            new = when (key) {
                TORQUE_PID_RPM -> new.copy(obdRpm = Dato.Valor(v.toInt()))
                TORQUE_PID_SPEED -> new.copy(obdSpeed = Dato.Valor(v.toInt()))
                TORQUE_PID_COOLANT -> new.copy(coolantTemp = Dato.Valor(v.toInt()))
                TORQUE_PID_LOAD -> new.copy(engineLoad = Dato.Valor(v))
                TORQUE_PID_BOOST -> new.copy(turboBoost = Dato.Valor(v))
                TORQUE_PID_VOLTAGE -> new.copy(batteryVoltage = Dato.Valor(v))
                else -> new
            }
        }
        lastObdEventMs = now
        val resolved = resolverPrioridades(new)
        if (resolved != old) emitCoalesced(resolved)
    }

    fun registrar() {
        synchronized(receiverLock) {
            if (receptorRegistrado) return
            if (!scope.isActive) scope = CoroutineScope(DispatcherProvider.default + SupervisorJob())
            val canFilter = IntentFilter().apply { CAN_ACTIONS.forEach { addAction(it) } }
            val torqueFilter = IntentFilter(TORQUE_ACTION)
            androidx.core.content.ContextCompat.registerReceiver(appContext, carReceiver, canFilter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            androidx.core.content.ContextCompat.registerReceiver(appContext, torqueReceiver, torqueFilter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            receptorRegistrado = true
            val now = android.os.SystemClock.elapsedRealtime()
            lastCanEventMs = now
            lastObdEventMs = now
            val initial = resolverPrioridades(currentState().copy(
                canTimedOut = false,
                obdTimedOut = false,
                lastCanEventMs = now,
                lastObdEventMs = now,
                timeout = false
            ))
            if (initial != currentState()) emitCoalesced(initial)
            iniciarWatchdogLoop()
        }
    }

    fun desregistrar() {
        synchronized(receiverLock) {
            if (!receptorRegistrado) return
            scope.cancel()
            emitJob = null
            synchronized(stateLock) { pendingState = null }
            receptorRegistrado = false
            try {
                appContext.unregisterReceiver(carReceiver)
                appContext.unregisterReceiver(torqueReceiver)
            } catch (e: Exception) { /* canal ya cerrado */ }
        }
    }

    private fun iniciarWatchdogLoop() {
        scope.launch {
            while (isActive) {
                delay(2_000L)
                val now = android.os.SystemClock.elapsedRealtime()
                val old = currentState()
                var new = old
                if (!old.canTimedOut && now - lastCanEventMs >= SOURCE_TIMEOUT_MS) {
                    new = new.copy(
                        lucesEncendidas = Dato.Desconocido,
                        lucesLargasActivas = Dato.Desconocido,
                        frenoActivo = Dato.Desconocido,
                        temperaturaExterior = Dato.Desconocido,
                        puertaAbierta = Dato.Desconocido,
                        tempHvacConductor = Dato.Desconocido,
                        canRpm = Dato.Desconocido,
                        canSpeed = Dato.Desconocido,
                        canTimedOut = true
                    )
                }
                if (!old.obdTimedOut && now - lastObdEventMs >= SOURCE_TIMEOUT_MS) {
                    new = new.copy(
                        turboBoost = Dato.Desconocido,
                        engineLoad = Dato.Desconocido,
                        coolantTemp = Dato.Desconocido,
                        batteryVoltage = Dato.Desconocido,
                        obdRpm = Dato.Desconocido,
                        obdSpeed = Dato.Desconocido,
                        obdTimedOut = true
                    )
                }
                new = resolverPrioridades(new)
                if (new != old) {
                    emitCoalesced(new)
                }
            }
        }
    }

    fun dumpTelemetryState() { /* ... */ }
}

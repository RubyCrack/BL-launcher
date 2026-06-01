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

    // Watchdog basado en timestamp: cero allocations por evento CAN.
    // El loop duerme 2s entre comprobaciones → coste CPU irrelevante.
    // @Volatile: lastEventMs se escribe desde el hilo del BroadcastReceiver
    // y se lee desde el loop del watchdog (hilo de Default dispatcher).
    @Volatile private var lastEventMs: Long = 0L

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

    private fun extraerVelocidad(intent: Intent, fallback: Int): Int {
        return when {
            intent.hasExtra("speed") -> intent.getIntExtra("speed", 0)
            intent.hasExtra("vehicle_speed") -> intent.getIntExtra("vehicle_speed", 0)
            intent.hasExtra("car_speed") -> intent.getIntExtra("car_speed", 0)
            intent.hasExtra("speedFloat") -> intent.getFloatExtra("speedFloat", 0f).toInt()
            else -> fallback
        }
    }

    private fun extraerRpm(intent: Intent, fallback: Int): Int {
        return when {
            intent.hasExtra("rpm") -> intent.getIntExtra("rpm", 0)
            intent.hasExtra("engine_rpm") -> intent.getIntExtra("engine_rpm", 0)
            intent.hasExtra("engineRpm") -> intent.getIntExtra("engineRpm", 0)
            else -> fallback
        }
    }

    private fun extraerLucesCortas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("light_near") -> Dato.Valor(intent.getIntExtra("light_near", 0) == 1)
            intent.hasExtra("headlight") -> Dato.Valor(intent.getIntExtra("headlight", 0) == 1)
            else -> fallback
        }
    }

    private fun extraerLucesLargas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("light_far") -> Dato.Valor(intent.getIntExtra("light_far", 0) == 1)
            intent.hasExtra("highBeam") -> Dato.Valor(intent.getIntExtra("highBeam", 0) == 1)
            else -> fallback
        }
    }

    private fun extraerFreno(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("brake") -> Dato.Valor(intent.getIntExtra("brake", 0) == 1)
            intent.hasExtra("brakeLight") -> Dato.Valor(intent.getIntExtra("brakeLight", 0) == 1)
            else -> fallback
        }
    }

    private fun extraerPuertas(intent: Intent, fallback: Dato<Boolean>): Dato<Boolean> {
        return when {
            intent.hasExtra("door") -> Dato.Valor(intent.getIntExtra("door", 0) > 0)
            intent.hasExtra("door_all") -> Dato.Valor(intent.getIntExtra("door_all", 0) > 0)
            else -> fallback
        }
    }

    private val TEMP_CENTINELA = Int.MIN_VALUE.toFloat()

    private fun extraerTemperaturaExterior(intent: Intent, fallback: Dato<Int>): Dato<Int> {
        val raw: Float? = when {
            intent.hasExtra("out_temp") -> intent.getFloatExtra("out_temp", TEMP_CENTINELA)
            intent.hasExtra("exterior_temp") -> intent.getFloatExtra("exterior_temp", TEMP_CENTINELA)
            else -> null
        }
        return if (raw == null || raw <= -500f) fallback else Dato.Valor(raw.toInt())
    }

    private fun extraerTempHvacConductor(intent: Intent, fallback: Dato<Float>): Dato<Float> {
        val raw: Float? = when {
            intent.hasExtra("driver_temp") -> intent.getFloatExtra("driver_temp", TEMP_CENTINELA)
            intent.hasExtra("hvac_temp_l") -> intent.getFloatExtra("hvac_temp_l", TEMP_CENTINELA)
            else -> null
        }
        return if (raw == null || raw <= -500f) fallback else Dato.Valor(raw)
    }

    private fun procesarCarinfo(intent: Intent) {
        val old = currentState()
        val new = old.copy(
            velocidad = extraerVelocidad(intent, old.velocidad),
            rpm = extraerRpm(intent, old.rpm),
            lucesEncendidas = extraerLucesCortas(intent, old.lucesEncendidas),
            lucesLargasActivas = extraerLucesLargas(intent, old.lucesLargasActivas),
            frenoActivo = extraerFreno(intent, old.frenoActivo),
            puertaAbierta = extraerPuertas(intent, old.puertaAbierta),
            temperaturaExterior = extraerTemperaturaExterior(intent, old.temperaturaExterior),
            timeout = false
        )
        if (new != old) emitCoalesced(new)
        reiniciarWatchdog()
    }

    private fun procesarHvac(intent: Intent) {
        val old = currentState()
        val new = old.copy(
            temperaturaExterior = extraerTemperaturaExterior(intent, old.temperaturaExterior),
            tempHvacConductor = extraerTempHvacConductor(intent, old.tempHvacConductor),
            timeout = false
        )
        if (new != old) emitCoalesced(new)
        reiniciarWatchdog()
    }

    private fun procesarTorque(intent: Intent) {
        val keys = intent.getStringArrayExtra("keys") ?: return
        val values = intent.getFloatArrayExtra("values") ?: return
        val count = minOf(keys.size, values.size)
        if (count == 0) return
        val old = currentState()
        var new = old
        for (i in 0 until count) {
            val key = keys[i]
            val v = values[i]
            new = when (key) {
                TORQUE_PID_RPM -> new.copy(rpm = v.toInt())
                TORQUE_PID_SPEED -> new.copy(velocidad = v.toInt())
                TORQUE_PID_COOLANT -> new.copy(coolantTemp = Dato.Valor(v.toInt()))
                TORQUE_PID_LOAD -> new.copy(engineLoad = Dato.Valor(v))
                TORQUE_PID_BOOST -> new.copy(turboBoost = Dato.Valor(v))
                TORQUE_PID_VOLTAGE -> new.copy(batteryVoltage = Dato.Valor(v))
                else -> new
            }
        }
        if (new != old) { emitCoalesced(new.copy(timeout = false)); reiniciarWatchdog() }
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
            lastEventMs = android.os.SystemClock.elapsedRealtime()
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

    private fun reiniciarWatchdog() {
        lastEventMs = android.os.SystemClock.elapsedRealtime()
    }

    // Loop único: se lanza una sola vez en registrar() y vive hasta scope.cancel().
    // Comprueba cada 2s si han pasado 10s sin evento → activa timeout.
    // Sin cancel/launch por evento: cero allocations en el hot-path CAN.
    private fun iniciarWatchdogLoop() {
        scope.launch {
            while (isActive) {
                delay(2_000L)
                val s = currentState()
                if (!s.timeout && android.os.SystemClock.elapsedRealtime() - lastEventMs >= 10_000L) {
                    emitCoalesced(s.copy(timeout = true))
                }
            }
        }
    }

    fun dumpTelemetryState() { /* ... */ }
}

package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.policy.CanHealthRecoveryPolicy
import com.ruben.launcherruby.hardware.canbus.policy.ReceiverRegistrationTransaction
import com.ruben.launcherruby.hardware.canbus.policy.classifyIcarSample
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/**
 * CarTelemetryManager v4.1 — BlackBird Launcher
 *
 * FIXES v4.1 sobre v4.0:
 *
 *  FIX-TIMESTAMP-DUAL  lastCanEventMs y lastObdEventMs existían como
 *         campos @Volatile Y como campos dentro de CarState, creando dos
 *         fuentes de verdad para el mismo timestamp. El watchdog leía los
 *         campos @Volatile mientras procesarCarinfo escribía también en
 *         state.lastCanEventMs: podían divergir durante el delay de
 *         emitCoalesced (hasta 40ms). Solución: los campos @Volatile son
 *         la ÚNICA fuente de verdad para el watchdog. CarState.lastCanEventMs
 *         y CarState.lastObdEventMs se mantienen para observabilidad externa
 *         (UI, dump) pero el watchdog solo lee los campos @Volatile.
 *
 *  FIX-EMITJOB-ZOMBIE  desregistrar() cancelaba el scope pero dejaba
 *         emitJob apuntando al Job del scope anterior (ya cancelado).
 *         En el siguiente registrar(), emitJob?.isActive retornaba false
 *         correctamente, pero la referencia al Job zombie permanecía hasta
 *         la primera emisión. Solución: desregistrar() pone emitJob = null
 *         junto al pendingState = null (ya existente), limpiando la referencia.
 *
 *  FIX-MODO-BUSQUEDA  MODO_BUSQUEDA era un val hardcodeado a false, no
 *         activable en campo sin recompilar — inconsistente con FIX-BUILDCONFIG
 *         de RadarOverlayManager. Reemplazado por Log.isLoggable para que
 *         pueda activarse con:
 *         adb shell setprop log.tag.BBird_Sniffer D
 *
 * FIXES heredados de v4.0:
 *
 *  Gestión de múltiples fuentes: CANbus nativo (Jancar/SYU) y OBD-II
 *  vía Torque Pro (Broadcast API).
 *  emitCoalesced: coalescencia a 40ms para evitar flood de StateFlow.
 *  resolverPrioridades: CAN para RPM, OBD para velocidad — la asimetría
 *    es intencionada. El CANbus PSA es más fiable para RPM; OBD evita la
 *    inconsistencia de unidades de velocidad entre fabricantes de head unit.
 *  RECEIVER_EXPORTED en API 33+ (Android 13).
 */
class CarTelemetryManager(
    context: Context,
    // FIX-C3: ProfilePrefsManager recibido por constructor para compartir la misma
    // instancia que HomeActivity/HomeViewModel. Sin esto, TELEMETRY_SOURCE podría
    // leerse del perfil equivocado tras un cambio rápido de PAPA ↔ RUBEN.
    private val profilePrefs: ProfilePrefsManager
) {

    private val appContext: Context = context.applicationContext

    data class CarState(
        val lucesEncendidas:     Int     = UNKNOWN_INT,
        val lucesLargasActivas:  Int     = UNKNOWN_INT,
        val frenoActivo:         Int     = UNKNOWN_INT,
        val temperaturaExterior: Int     = UNKNOWN_INT,
        val puertaAbierta:       Int     = UNKNOWN_INT,
        val doorMask:            Int     = UNKNOWN_INT,
        val lightMask:           Int     = UNKNOWN_INT,
        val rangeKm:             Int     = UNKNOWN_INT,
        val rpm:                 Int           = 0,
        val velocidad:           Int           = 0,
        val canRpm:              Int     = UNKNOWN_INT,
        val obdRpm:              Int     = UNKNOWN_INT,
        val canSpeed:            Int     = UNKNOWN_INT,
        val obdSpeed:            Int     = UNKNOWN_INT,
        val canTimedOut:         Boolean       = true,
        val obdTimedOut:         Boolean       = true,
        val torqueInstalled:     Boolean       = false,
        val lastObdPidName:      String        = "",
        // Marcadores de "hemos recibido alguna vez datos de esta fuente".
        // Una vez true, no vuelven a false. Se usan para distinguir
        // TIMEOUT (tuvimos datos y los perdimos) de UNKNOWN (nunca hubo).
        val everReceivedCan:     Boolean       = false,
        val everReceivedObd:     Boolean       = false,
        val tempHvacConductor:   Float   = UNKNOWN_FLOAT,
        val timeout:             Boolean       = false,

        // ── Datos OBD-II / Torque ──────────────────────────────────────────
        val turboBoost:          Float   = UNKNOWN_FLOAT,
        val engineLoad:          Float   = UNKNOWN_FLOAT,
        val coolantTemp:         Int     = UNKNOWN_INT,
        val batteryVoltage:      Float   = UNKNOWN_FLOAT,
        // Temperatura de aire de admisión (PID 0x0F) y de aceite (PID 0x5C).
        // Solo llegan por OBD-II/Torque: la CAN PSA no las expone. El vGate
        // iCar Pro 2S reporta admisión de forma fiable en el DV6 HDi; el aceite
        // (0x5C) puede no estar soportado por la EDC17 — quedará en UNKNOWN.
        val intakeTemp:          Int     = UNKNOWN_INT,
        val oilTemp:             Int     = UNKNOWN_INT,
        // Consumo (L/100km). ÚNICA fuente: Torque OBD. La caja G-RZ-PSA65 va por
        // CAN-B (confort) y es sorda a la telemetría de motor de CAN-C (RPM 0x0B6,
        // consumo 0x0F7), así que el ordenador de viaje PSA reporta 0/sentinel. Los
        // PIDs de consumo de Torque son calculados (ff12xx); hash por confirmar con
        // la captura TORQUE_PIDS. NaN = sin dato.
        val instantConsumption:  Float   = UNKNOWN_FLOAT,
        val avgConsumption:      Float   = UNKNOWN_FLOAT,
        // Posición de acelerador (%, PID 0x11) y presión de admisión/MAP (kPa, PID 0x0B).
        // Estándar Mode-01, pero SOLO por OBD-II/Torque (la CAN PSA no los expone) y aún
        // sin confirmar en captura para este vehículo — ver torque_pid_map_and_capture.md.
        // NaN = sin dato, no un cero falso.
        val throttlePosition:    Float   = UNKNOWN_FLOAT,
        val mapPressure:         Float   = UNKNOWN_FLOAT
    )

    private val _state = MutableStateFlow(CarState())
    val state: StateFlow<CarState> = _state.asStateFlow()
    // FIX-C3: profilePrefs ahora es parámetro del constructor (ver firma de clase).

    private var scope = CoroutineScope(DispatcherProvider.default + SupervisorJob())
    private var receptorRegistrado = false
    private val receiverLock = Any()
    private val stateLock = Any()
    private var pendingState: CarState? = null
    private var emitJob: Job? = null
    private var nativeCanJob: Job? = null
    private var jancarCarJob: Job? = null
    private var receiverThread: HandlerThread? = null
    private var receiverHandler: Handler? = null
    private val nativeCanRecoveryPolicy = CanHealthRecoveryPolicy(
        gracePeriodMs = NATIVE_CAN_RECOVERY_GRACE_MS,
        retryIntervalMs = NATIVE_CAN_RECOVERY_INTERVAL_MS,
        maxAttempts = NATIVE_CAN_RECOVERY_MAX_ATTEMPTS
    )

    // FIX-TIMESTAMP-DUAL: fuente de verdad única para el watchdog.
    // Escritos desde receiverThread (broadcast callbacks), leídos desde
    // el scope de coroutines (watchdog). @Volatile garantiza visibilidad
    // cruzada de hilos sin sincronización.
    @Volatile private var lastCanEventMs: Long = 0L
    @Volatile private var lastCanDriveEventMs: Long = 0L
    // Público para que HomeTelemetryFormatter pueda mostrar "hace Xs"
    // sin inyectar timestamps en CarState (que romperían la igualdad).
    @Volatile var lastObdEventMs: Long = 0L
        private set

    // Throttle del volcado de PIDs al registro CAN. Solo lo toca receiverThread.
    private var lastTorqueSessionLogMs: Long = 0L

    // FIX-MODO-BUSQUEDA: activable en campo sin recompilar via:
    // adb shell setprop log.tag.BBird_Sniffer D
    private val MODO_BUSQUEDA: Boolean
        get() = Log.isLoggable("BBird_Sniffer", Log.DEBUG)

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

    private val TORQUE_ACTION       = "org.prowl.torque.DATA_RECEIVED"
    private val TORQUE_PID_RPM      = "ff100c"
    private val TORQUE_PID_SPEED    = "ff100d"
    private val TORQUE_PID_COOLANT  = "ff1005"
    private val TORQUE_PID_LOAD     = "ff1004"
    private val TORQUE_PID_BOOST    = "ff1102"
    private val TORQUE_PID_VOLTAGE  = "ff1042"
    // Torque codifica los PID estándar Mode-01 como "ff10" + PID hex:
    //   0x0F Intake Air Temp -> ff100f   |   0x5C Engine Oil Temp -> ff105c
    private val TORQUE_PID_INTAKE   = "ff100f"
    private val TORQUE_PID_OIL      = "ff105c"
    // Estándar Mode-01: 0x11 Throttle Position -> ff1011  |  0x0B Intake MAP -> ff100b.
    // Candidatos SIN confirmar por captura para este vehículo (ver doc de PIDs Torque).
    private val TORQUE_PID_THROTTLE = "ff1011"
    private val TORQUE_PID_MAP      = "ff100b"
    // Consumo: PIDs CALCULADOS por Torque (rango ff12xx), no OBD estándar. El hash
    // exacto y la unidad dependen de la config de Torque, así que estos son
    // candidatos POR CONFIRMAR con la captura TORQUE_PIDS del vehículo. Torque debe
    // estar en L/100km para que el valor tenga sentido en el gauge. Si el hash real
    // difiere, es un cambio de una línea aquí.
    private val TORQUE_PID_INST_CONS = "ff125a"   // L/100km instantáneo (candidato)
    private val TORQUE_PID_AVG_CONS  = "ff125c"   // L/100km medio de viaje (candidato)
    private val TORQUE_PACKAGE       = "org.prowl.torque"
    private val EMIT_FRAME_MS       = 40L
    private val SOURCE_TIMEOUT_MS   = 10_000L
    // Una línea de PIDs cada 2 s basta para descubrir qué responde el vehículo
    // sin llenar el .txt de reemisiones de RPM/velocidad.
    private val TORQUE_SESSION_LOG_INTERVAL_MS = 2_000L

    @Volatile private var cachedTelemetrySource: String = SOURCE_AUTO
    @Volatile private var cachedTelemetrySourceTimeMs: Long = 0L

    private val telemetrySource: String
        get() {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - cachedTelemetrySourceTimeMs > 2000L) {
                cachedTelemetrySource = normalizeTelemetrySource(
                    profilePrefs.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE)
                )
                cachedTelemetrySourceTimeMs = now
            }
            return cachedTelemetrySource
        }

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
                action.endsWith("hvacinfo") -> procesarHvac(intent)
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

    // Vuelca los pares clave/valor que Torque emite por broadcast. Sirve para
    // descubrir qué PIDs responde el vGate iCar Pro 2S en este vehículo antes
    // de mapearlos. Las claves conocidas se anotan con su nombre legible.
    private fun snifferDumpTorque(keys: Array<String>, values: FloatArray, count: Int) {
        val sb = StringBuilder().appendLine("════ TORQUE PIDs ($count) ════")
        for (i in 0 until count) {
            val key = keys[i]
            val name = when (key.lowercase()) {
                TORQUE_PID_RPM     -> "RPM"
                TORQUE_PID_SPEED   -> "SPEED"
                TORQUE_PID_COOLANT -> "COOLANT"
                TORQUE_PID_LOAD    -> "LOAD"
                TORQUE_PID_BOOST   -> "BOOST"
                TORQUE_PID_VOLTAGE -> "VOLTAGE"
                TORQUE_PID_INTAKE  -> "INTAKE"
                TORQUE_PID_OIL     -> "OIL"
                TORQUE_PID_THROTTLE -> "THROTTLE"
                TORQUE_PID_MAP     -> "MAP"
                else               -> "?"
            }
            sb.appendLine("  $key\t[$name]\t= ${values[i]}")
        }
        Log.d("BBird_Sniffer", sb.toString())
    }

    // Vía sin adb: si hay un registro CAN activo, escribe una línea compacta con
    // todos los PIDs que Torque emite en ese instante, throttled para no inundar
    // el .txt (Torque reemite RPM/velocidad varias veces por segundo). Solo se
    // llama desde receiverThread, así que lastTorqueSessionLogMs no necesita
    // sincronización. La línea se exporta al USB al detener el registro.
    private fun logTorquePidsToSession(keys: Array<String>, values: FloatArray, count: Int) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastTorqueSessionLogMs < TORQUE_SESSION_LOG_INTERVAL_MS) return
        lastTorqueSessionLogMs = now
        val sb = StringBuilder("TORQUE_PIDS n=").append(count)
        for (i in 0 until count) {
            sb.append(' ').append(keys[i]).append('=').append(values[i])
        }
        CanBusDiagnosticLogger.log(sb.toString())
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
            is Float  -> raw
            is Double -> raw.toFloat()
            is Int    -> raw.toFloat()
            is Long   -> raw.toFloat()
            is Short  -> raw.toFloat()
            is Byte   -> raw.toFloat()
            is String -> raw.trim().replace(',', '.').toFloatOrNull()
            else      -> null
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
            is Number  -> raw.toInt() != 0
            is String  -> when (raw.trim().lowercase()) {
                "1", "true", "on", "yes"   -> true
                "0", "false", "off", "no"  -> false
                else                       -> null
            }
            else -> null
        }
    }

    private fun extraerVelocidad(intent: Intent, fallback: Int): Int {
        return when {
            intent.hasExtra("speed")         -> intent.safeIntExtra("speed")        ?: fallback
            intent.hasExtra("vehicle_speed") -> intent.safeIntExtra("vehicle_speed") ?: fallback
            intent.hasExtra("car_speed")     -> intent.safeIntExtra("car_speed")     ?: fallback
            intent.hasExtra("speedFloat")    -> intent.safeIntExtra("speedFloat")    ?: fallback
            else                             -> fallback
        }
    }

    private fun extraerRpm(intent: Intent, fallback: Int): Int {
        return when {
            intent.hasExtra("rpm")        -> intent.safeIntExtra("rpm")        ?: fallback
            intent.hasExtra("engine_rpm") -> intent.safeIntExtra("engine_rpm") ?: fallback
            intent.hasExtra("engineRpm")  -> intent.safeIntExtra("engineRpm")  ?: fallback
            else                          -> fallback
        }
    }

    private fun extraerLucesCortas(intent: Intent, fallback: Int): Int {
        return when {
            intent.hasExtra("light_near") -> intent.safeBooleanExtra("light_near").toTelemetryInt(fallback)
            intent.hasExtra("headlight")  -> intent.safeBooleanExtra("headlight").toTelemetryInt(fallback)
            else                          -> fallback
        }
    }

    private fun extraerLucesLargas(intent: Intent, fallback: Int): Int {
        return when {
            intent.hasExtra("light_far") -> intent.safeBooleanExtra("light_far").toTelemetryInt(fallback)
            intent.hasExtra("highBeam")  -> intent.safeBooleanExtra("highBeam").toTelemetryInt(fallback)
            else                         -> fallback
        }
    }

    private fun extraerFreno(intent: Intent, fallback: Int): Int {
        return when {
            intent.hasExtra("brake")      -> intent.safeBooleanExtra("brake").toTelemetryInt(fallback)
            intent.hasExtra("brakeLight") -> intent.safeBooleanExtra("brakeLight").toTelemetryInt(fallback)
            else                          -> fallback
        }
    }

    private fun extraerPuertas(intent: Intent, fallback: Int): Int {
        return when {
            intent.hasExtra("door")     -> intent.safeBooleanExtra("door").toTelemetryInt(fallback)
            intent.hasExtra("door_all") -> intent.safeBooleanExtra("door_all").toTelemetryInt(fallback)
            else                        -> fallback
        }
    }

    private fun Boolean?.toTelemetryInt(fallback: Int): Int =
        when (this) {
            true  -> 1
            false -> 0
            null  -> fallback
        }

    private fun extraerTemperaturaExterior(intent: Intent, fallback: Int): Int {
        val raw: Float? = when {
            intent.hasExtra("out_temp")      -> intent.safeFloatExtra("out_temp")
            intent.hasExtra("exterior_temp") -> intent.safeFloatExtra("exterior_temp")
            else                             -> null
        }
        return raw?.toInt()?.takeIf(::isValidExteriorTempC) ?: fallback
    }

    private fun extraerTempHvacConductor(intent: Intent, fallback: Float): Float {
        val raw: Float? = when {
            intent.hasExtra("driver_temp") -> intent.safeFloatExtra("driver_temp")
            intent.hasExtra("hvac_temp_l") -> intent.safeFloatExtra("hvac_temp_l")
            else                           -> null
        }
        return if (raw == null || raw <= -500f) fallback else raw
    }

    /**
     * Resuelve la prioridad de fuentes para RPM y velocidad.
     *
     * Asimetría corregida:
     *  - RPM: prioridad OBD sobre CAN. Se ha confirmado que la caja CAN (tipo B)
     *    no emite información del motor (red CAN-C), por lo que las RPM reales
     *    solo llegan por OBD-II (Torque).
     *  - Velocidad: prioridad OBD sobre CAN. El CANbus PSA puede emitir
     *    velocidad en unidades distintas según el fabricante de la head unit;
     *    OBD-II estandariza en km/h en el PID 0x0D.
     */
    private fun resolverPrioridades(state: CarState): CarState {
        val source = telemetrySource
        val canEnabled = source != SOURCE_TORQUE
        val torqueEnabled = source == SOURCE_AUTO || source == SOURCE_TORQUE
        val resolvedRpm =
            state.obdRpm.takeIf { torqueEnabled && !state.obdTimedOut && it != UNKNOWN_INT }
                ?: state.canRpm.takeIf { canEnabled && !state.canTimedOut && it != UNKNOWN_INT }
                ?: 0
        val resolvedSpeed =
            state.obdSpeed.takeIf { torqueEnabled && !state.obdTimedOut && it != UNKNOWN_INT }
                ?: state.canSpeed.takeIf { canEnabled && !state.canTimedOut && it != UNKNOWN_INT }
                ?: 0
        return state.copy(
            rpm       = resolvedRpm,
            velocidad = resolvedSpeed,
            timeout   = when (source) {
                SOURCE_TORQUE -> state.obdTimedOut
                else -> state.canTimedOut && (source != SOURCE_AUTO || state.obdTimedOut)
            }
        )
    }

    private fun procesarCarinfo(intent: Intent) {
        if (telemetrySource != SOURCE_AUTO) return
        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        // FIX-TIMESTAMP-DUAL: escribir el campo @Volatile (fuente del watchdog).
        lastCanEventMs = now
        lastCanDriveEventMs = now
        val new = resolverPrioridades(old.copy(
            canSpeed           = extraerVelocidad(intent, old.canSpeed),
            canRpm             = extraerRpm(intent, old.canRpm),
            lucesEncendidas    = extraerLucesCortas(intent, old.lucesEncendidas),
            lucesLargasActivas = extraerLucesLargas(intent, old.lucesLargasActivas),
            frenoActivo        = extraerFreno(intent, old.frenoActivo),
            puertaAbierta      = extraerPuertas(intent, old.puertaAbierta),
            doorMask           = old.doorMask,
            lightMask          = old.lightMask,
            temperaturaExterior = extraerTemperaturaExterior(intent, old.temperaturaExterior),
            canTimedOut        = false,
            everReceivedCan    = true
        ))
        if (new != old) emitCoalesced(new)
    }

    private fun procesarHvac(intent: Intent) {
        if (telemetrySource != SOURCE_AUTO) return
        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        // FIX-TIMESTAMP-DUAL: escribir el campo @Volatile.
        lastCanEventMs = now
        val new = resolverPrioridades(old.copy(
            temperaturaExterior = extraerTemperaturaExterior(intent, old.temperaturaExterior),
            tempHvacConductor   = extraerTempHvacConductor(intent, old.tempHvacConductor),
            canTimedOut         = false,
            everReceivedCan     = true
        ))
        if (new != old) emitCoalesced(new)
    }

    private fun procesarTorque(intent: Intent) {
        if (!allowsTorque()) return
        val keys   = intent.getStringArrayExtra("keys")   ?: return
        val values = intent.getFloatArrayExtra("values")  ?: return
        val count  = minOf(keys.size, values.size)
        if (count == 0) return
        // Descubrimiento de PIDs. Dos vías:
        //  1) logcat (requiere adb): adb shell setprop log.tag.BBird_Sniffer D
        //  2) archivo de sesión CAN (sin adb): con un registro CAN activo, volcamos
        //     los pares clave=valor al .txt que se exporta al USB. Es la vía válida
        //     en radios sin root/adb: basta iniciar el registro desde Ajustes.
        if (MODO_BUSQUEDA) snifferDumpTorque(keys, values, count)
        logTorquePidsToSession(keys, values, count)
        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        // FIX-TIMESTAMP-DUAL: escribir el campo @Volatile UNA sola vez,
        // antes del bucle. La asignación duplicada al final del bucle que
        // existía en v4.0 era redundante y se elimina.
        lastObdEventMs = now
        var obdRpm = old.obdRpm
        var obdSpeed = old.obdSpeed
        var coolantTemp = old.coolantTemp
        var engineLoad = old.engineLoad
        var turboBoost = old.turboBoost
        var batteryVoltage = old.batteryVoltage
        var intakeTemp = old.intakeTemp
        var oilTemp = old.oilTemp
        var instConsumption = old.instantConsumption
        var avgConsumption = old.avgConsumption
        var throttlePosition = old.throttlePosition
        var mapPressure = old.mapPressure
        var lastPidName = old.lastObdPidName

        for (i in 0 until count) {
            val key = keys[i]
            val v   = values[i]
            if (!v.isFinite()) continue
            var matchedName: String? = null
            when {
                key.equals(TORQUE_PID_RPM, ignoreCase = true) -> { obdRpm = v.toInt(); matchedName = "RPM" }
                key.equals(TORQUE_PID_SPEED, ignoreCase = true) -> { obdSpeed = v.toInt(); matchedName = "SPEED" }
                key.equals(TORQUE_PID_COOLANT, ignoreCase = true) -> { coolantTemp = v.toInt(); matchedName = "COOLANT" }
                key.equals(TORQUE_PID_LOAD, ignoreCase = true) -> { engineLoad = v; matchedName = "LOAD" }
                key.equals(TORQUE_PID_BOOST, ignoreCase = true) -> { turboBoost = v; matchedName = "BOOST" }
                key.equals(TORQUE_PID_VOLTAGE, ignoreCase = true) -> { batteryVoltage = v; matchedName = "VOLTAGE" }
                key.equals(TORQUE_PID_INTAKE, ignoreCase = true) -> { intakeTemp = v.toInt(); matchedName = "INTAKE" }
                key.equals(TORQUE_PID_OIL, ignoreCase = true) -> { oilTemp = v.toInt(); matchedName = "OIL" }
                key.equals(TORQUE_PID_INST_CONS, ignoreCase = true) -> { instConsumption = v; matchedName = "INST_CONS" }
                key.equals(TORQUE_PID_AVG_CONS, ignoreCase = true) -> { avgConsumption = v; matchedName = "AVG_CONS" }
                key.equals(TORQUE_PID_THROTTLE, ignoreCase = true) -> { throttlePosition = v; matchedName = "THROTTLE" }
                key.equals(TORQUE_PID_MAP, ignoreCase = true) -> { mapPressure = v; matchedName = "MAP" }
            }
            if (matchedName != null) {
                lastPidName = matchedName
            }
        }
        val new = old.copy(
            torqueInstalled = true,
            obdTimedOut = false,
            everReceivedObd = true,
            obdRpm = obdRpm,
            obdSpeed = obdSpeed,
            coolantTemp = coolantTemp,
            engineLoad = engineLoad,
            turboBoost = turboBoost,
            batteryVoltage = batteryVoltage,
            intakeTemp = intakeTemp,
            oilTemp = oilTemp,
            instantConsumption = instConsumption,
            avgConsumption = avgConsumption,
            throttlePosition = throttlePosition,
            mapPressure = mapPressure,
            lastObdPidName = lastPidName
        )
        val resolved = resolverPrioridades(new)
        if (resolved != old) emitCoalesced(resolved)
    }

    fun registrar() {
        synchronized(receiverLock) {
            if (receptorRegistrado) return
            if (!scope.isActive) scope = CoroutineScope(DispatcherProvider.default + SupervisorJob())
            ensureReceiverThread()
            val canFilter    = IntentFilter().apply { CAN_ACTIONS.forEach { addAction(it) } }
            val torqueFilter = IntentFilter(TORQUE_ACTION)
            val handler      = checkNotNull(receiverHandler)
            val transaction = ReceiverRegistrationTransaction<BroadcastReceiver>()
            try {
                transaction.register(carReceiver) {
                    registerTelemetryReceiver(carReceiver, canFilter, handler)
                }
                transaction.register(torqueReceiver) {
                    registerTelemetryReceiver(torqueReceiver, torqueFilter, handler)
                }
            } catch (e: Exception) {
                // Un fallo en el segundo registro no puede dejar activo el primero ni su hilo.
                transaction.rollback(::unregisterTelemetryReceiver)
                stopTelemetryWork()
                throw e
            }
            receptorRegistrado = true
            val old = currentState()
            val initial = old.copy(torqueInstalled = isTorqueInstalled())
            if (initial != old) emitCoalesced(initial)
            iniciarWatchdogLoop()
            observarCanbusNativo()
            observarJancarCarService()
        }
    }

    private fun isTorqueInstalled(): Boolean =
        appContext.packageManager.getLaunchIntentForPackage(TORQUE_PACKAGE) != null



    fun desregistrar() {
        synchronized(receiverLock) {
            if (!receptorRegistrado) return
            receptorRegistrado = false
            unregisterTelemetryReceiver(carReceiver)
            unregisterTelemetryReceiver(torqueReceiver)
            stopTelemetryWork()
        }
    }

    private fun unregisterTelemetryReceiver(receiver: BroadcastReceiver) {
        runCatching { appContext.unregisterReceiver(receiver) }
    }

    private fun stopTelemetryWork() {
        scope.cancel()
        // FIX-EMITJOB-ZOMBIE: limpiar emitJob junto a pendingState para no
        // dejar una referencia al Job del scope anterior. El siguiente
        // registrar() crea un scope nuevo; si emitJob no es null apunta
        // a un Job cancelado, emitJob?.isActive es false (correcto), pero
        // la referencia zombie ocupa memoria hasta la primera emisión nueva.
        synchronized(stateLock) {
            pendingState = null
            emitJob = null
        }
        nativeCanJob = null
        jancarCarJob = null
        nativeCanRecoveryPolicy.reset()
        stopReceiverThread()
    }

    private fun observarCanbusNativo() {
        if (nativeCanJob?.isActive == true) return
        nativeCanJob = scope.launch {
            JancarCanBusClient.state.collectLatest { nativeState ->
                procesarCanbusNativo(nativeState)
            }
        }
    }

    private fun procesarCanbusNativo(nativeState: JancarCanBusClient.NativeCanState) {
        if (!allowsAutoAiCan()) return
        val now = android.os.SystemClock.elapsedRealtime()
        nativeCanRecoveryPolicy.observeConnection(nativeState.connected, now)
        if (!nativeState.connected) return
        if (nativeState.lastDashboardAtMs <= 0L) return

        val old = currentState()
        val hasDriveData =
            nativeState.rpm != UNKNOWN_INT ||
                nativeState.speed != UNKNOWN_INT
        val hasAnyData =
            hasDriveData ||
                nativeState.rangeKm != UNKNOWN_INT ||
                nativeState.ambientTemp != UNKNOWN_INT ||
                nativeState.coolantTemp != UNKNOWN_INT

        if (!hasAnyData) return
        nativeCanRecoveryPolicy.observeUsefulData(now)

        lastCanEventMs = now
        if (hasDriveData) lastCanDriveEventMs = now

        val canCoolant = nativeState.coolantTemp
            .takeIf { old.obdTimedOut && it != UNKNOWN_INT }
            ?: old.coolantTemp
        val nativeAmbient = nativeState.ambientTemp.takeIf(::isValidExteriorTempC)

        val new = resolverPrioridades(old.copy(
            canRpm = nativeState.rpm.takeIf { it != UNKNOWN_INT } ?: old.canRpm,
            canSpeed = nativeState.speed.takeIf { it != UNKNOWN_INT } ?: old.canSpeed,
            rangeKm = nativeState.rangeKm.takeIf(::isValidRangeKm) ?: old.rangeKm,
            temperaturaExterior = nativeAmbient ?: old.temperaturaExterior,
            // AutoAI nativo NO expone faros: leftTurn/rightTurn/hazard son intermitentes/emergencia
            // y van a lightMask. Derivar lucesEncendidas de ellos encendía el tema oscuro con cada
            // intermitente. Los faros reales llegan por JancarCarService (headLightOn) y por el path
            // de intents (extraerLucesCortas), así que aquí se preserva el valor previo.
            lucesEncendidas = old.lucesEncendidas,
            lightMask = buildAutoAiLightMask(nativeState, old.lightMask),
            coolantTemp = canCoolant,
            canTimedOut = false,
            everReceivedCan = true
        ))

        if (new != old) emitCoalesced(new)
    }

    private fun observarJancarCarService() {
        if (jancarCarJob?.isActive == true) return
        jancarCarJob = scope.launch {
            JancarCarServiceClient.state.collectLatest { carServiceState ->
                procesarJancarCarService(carServiceState)
            }
        }
    }

    private fun procesarJancarCarService(carServiceState: JancarCarServiceClient.CarServiceState) {
        if (!allowsIcar()) return
        if (carServiceState.lastSampleAtMs <= 0L) return

        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        val hasDriveData =
            carServiceState.rpm != UNKNOWN_INT ||
                carServiceState.speed != UNKNOWN_INT
        val hasCanBodyData =
            carServiceState.doorMask != UNKNOWN_INT ||
                carServiceState.lightMask != UNKNOWN_INT ||
                carServiceState.headLightOn != null ||
                decodeJancarOutsideTempC(carServiceState.outsideTempRaw) != null
        val classification = classifyIcarSample(
            hasDriveData = hasDriveData,
            hasCanBodyData = hasCanBodyData,
            hasBatteryData = carServiceState.batteryVoltage.isFinite()
        )

        if (!classification.hasAnyTelemetry) return

        if (classification.refreshesCanHealth) lastCanEventMs = now
        if (hasDriveData) lastCanDriveEventMs = now
        val jancarOutsideTemp = decodeJancarOutsideTempC(carServiceState.outsideTempRaw)

        val new = resolverPrioridades(old.copy(
            canRpm = carServiceState.rpm.takeIf { it != UNKNOWN_INT } ?: old.canRpm,
            canSpeed = carServiceState.speed.takeIf { it != UNKNOWN_INT } ?: old.canSpeed,
            temperaturaExterior = jancarOutsideTemp ?: old.temperaturaExterior,
            puertaAbierta = carServiceState.doorMask.takeIf { it != UNKNOWN_INT && it != 0 }?.let { 1 }
                ?: carServiceState.doorMask.takeIf { it == 0 }
                ?: old.puertaAbierta,
            doorMask = carServiceState.doorMask.takeIf { it != UNKNOWN_INT } ?: old.doorMask,
            lightMask = carServiceState.lightMask.takeIf { it != UNKNOWN_INT } ?: old.lightMask,
            lucesEncendidas = carServiceState.headLightOn.toTelemetryInt(old.lucesEncendidas),
            lucesLargasActivas = old.lucesLargasActivas,
            // Solo pisa la tensión previa (que puede venir de Torque OBD) cuando ICar
            // trae una lectura válida; si el getExtraState falla, conserva la última.
            batteryVoltage = carServiceState.batteryVoltage.takeIf { it.isFinite() }
                ?: old.batteryVoltage,
            canTimedOut = old.canTimedOut && !classification.refreshesCanHealth,
            everReceivedCan = old.everReceivedCan || classification.refreshesCanHealth
        ))

        if (new != old) emitCoalesced(new)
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

    @Suppress("kotlin:S5322")
    private fun registerTelemetryReceiver(
        receiver: BroadcastReceiver,
        filter: IntentFilter,
        handler: Handler
    ) {
        // Torque Pro y los CANbus Jancar/SYU emiten broadcasts desde paquetes externos.
        // El receiver debe estar exportado para recibirlos; la seguridad se mantiene
        // limitando las acciones registradas y parseando extras con helpers tolerantes.
        // NOTA: RECEIVER_EXPORTED es obligatorio en Android 13+ (API 33) — sin él
        // el sistema descarta broadcasts de paquetes externos silenciosamente.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(
                receiver,
                filter,
                null,
                handler,
                Context.RECEIVER_EXPORTED
            )
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(receiver, filter, null, handler)
        }
    }

    private fun iniciarWatchdogLoop() {
        scope.launch {
            while (isActive) {
                delay(2_000L)
                val now = android.os.SystemClock.elapsedRealtime()
                val old = currentState()
                var new = old

                checkNativeCanHealth(now)
                // FIX-TIMESTAMP-DUAL: el watchdog lee SOLO los campos @Volatile.
                // No lee state.lastCanEventMs para evitar divergencia con el
                // delay de emitCoalesced (hasta 40ms entre write y StateFlow emit).
                new = checkCanTimeout(now, old, new)
                new = checkCanDriveTimeout(now, old, new)
                new = checkObdTimeout(now, old, new)

                new = resolverPrioridades(new)
                if (new != old) emitCoalesced(new)
            }
        }
    }

    private fun checkNativeCanHealth(nowMs: Long) {
        if (!allowsAutoAiCan()) return
        val recovery = nativeCanRecoveryPolicy.nextRecovery(nowMs) ?: return
        JancarCanBusClient.requestPassiveRecovery(
            reason = "connected_without_useful_dashboard_data",
            attempt = recovery.attempt
        )
    }

    private fun checkCanTimeout(now: Long, old: CarState, current: CarState): CarState {
        if (!old.canTimedOut && now - lastCanEventMs >= SOURCE_TIMEOUT_MS) {
            return current.copy(
                lucesEncendidas     = UNKNOWN_INT,
                lucesLargasActivas  = UNKNOWN_INT,
                frenoActivo         = UNKNOWN_INT,
                temperaturaExterior = UNKNOWN_INT,
                puertaAbierta       = UNKNOWN_INT,
                rangeKm             = UNKNOWN_INT,
                tempHvacConductor   = UNKNOWN_FLOAT,
                canRpm              = UNKNOWN_INT,
                canSpeed            = UNKNOWN_INT,
                canTimedOut         = true
            )
        }
        return current
    }

    private fun checkCanDriveTimeout(now: Long, old: CarState, current: CarState): CarState {
        if (!old.canTimedOut &&
            now - lastCanDriveEventMs >= SOURCE_TIMEOUT_MS &&
            (old.canRpm != UNKNOWN_INT || old.canSpeed != UNKNOWN_INT)
        ) {
            return current.copy(
                canRpm   = UNKNOWN_INT,
                canSpeed = UNKNOWN_INT
            )
        }
        return current
    }

    private fun checkObdTimeout(now: Long, old: CarState, current: CarState): CarState {
        if (!old.obdTimedOut && now - lastObdEventMs >= SOURCE_TIMEOUT_MS) {
            return current.copy(
                turboBoost     = UNKNOWN_FLOAT,
                engineLoad     = UNKNOWN_FLOAT,
                coolantTemp    = UNKNOWN_INT,
                batteryVoltage = UNKNOWN_FLOAT,
                intakeTemp     = UNKNOWN_INT,
                oilTemp        = UNKNOWN_INT,
                // Consumo se limpia al caer OBD; si la CAN sigue viva, su siguiente
                // frame de dashboard lo repuebla. Igual criterio en checkCanTimeout.
                instantConsumption = UNKNOWN_FLOAT,
                avgConsumption     = UNKNOWN_FLOAT,
                obdRpm         = UNKNOWN_INT,
                obdSpeed       = UNKNOWN_INT,
                obdTimedOut    = true
            )
        }
        return current
    }

    fun dumpTelemetryState() { /* ... */ }

    private fun allowsTorque(): Boolean =
        telemetrySource.let { it == SOURCE_AUTO || it == SOURCE_TORQUE }

    private fun allowsAutoAiCan(): Boolean =
        telemetrySource.let { it == SOURCE_AUTO || it == SOURCE_AUTOAI }

    private fun allowsIcar(): Boolean =
        telemetrySource.let { it == SOURCE_AUTO || it == SOURCE_ICAR }

    private fun buildAutoAiLightMask(nativeState: JancarCanBusClient.NativeCanState, fallback: Int): Int {
        if (nativeState.leftTurn == UNKNOWN_INT &&
            nativeState.rightTurn == UNKNOWN_INT &&
            nativeState.hazard == UNKNOWN_INT
        ) return fallback

        var mask = 0
        if (nativeState.leftTurn > 0) mask = mask or LIGHT_MASK_LEFT
        if (nativeState.rightTurn > 0) mask = mask or LIGHT_MASK_RIGHT
        if (nativeState.hazard > 0) mask = mask or LIGHT_MASK_HAZARD
        return mask
    }

    private fun isValidExteriorTempC(value: Int): Boolean =
        value in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C

    private fun isValidRangeKm(value: Int): Boolean =
        value in RANGE_KM_MIN..RANGE_KM_MAX

    private fun decodeJancarOutsideTempC(rawValue: Int): Int? {
        if (rawValue == UNKNOWN_INT || rawValue == JANCAR_OUTSIDE_TEMP_UNKNOWN) return null

        val high = (rawValue and JANCAR_TEMP_HIGH_MASK) shr JANCAR_TEMP_HIGH_SHIFT
        val low = rawValue and JANCAR_TEMP_LOW_MASK
        val dotType = (low and JANCAR_TEMP_DOT_MASK) shr JANCAR_TEMP_DOT_SHIFT
        val celsiusRaw = if ((low and JANCAR_TEMP_UNIT_F_FLAG) == 0) {
            high - JANCAR_TEMP_SIGN_BASE_C.toFloat()
        } else {
            val fahrenheit = high - JANCAR_TEMP_SIGN_BASE_F.toFloat()
            (fahrenheit - FAHRENHEIT_FREEZING_POINT) * CELSIUS_NUMERATOR / CELSIUS_DENOMINATOR
        }
        val offset = if (dotType == JANCAR_TEMP_HALF_DOT) {
            if (celsiusRaw < 0f) -JANCAR_TEMP_HALF_OFFSET else JANCAR_TEMP_HALF_OFFSET
        } else {
            0f
        }
        val rounded = (celsiusRaw + offset).roundToInt()
        return rounded.takeIf(::isValidExteriorTempC)
    }

    private fun normalizeTelemetrySource(value: String): String =
        when (value.lowercase()) {
            SOURCE_AUTOAI -> SOURCE_AUTOAI
            SOURCE_ICAR -> SOURCE_ICAR
            SOURCE_TORQUE -> SOURCE_TORQUE
            else -> SOURCE_AUTO
        }

    companion object {
        const val UNKNOWN_INT = Int.MIN_VALUE
        val UNKNOWN_FLOAT: Float = Float.NaN
        const val SOURCE_AUTO = "auto"
        const val SOURCE_AUTOAI = "autoai"
        const val SOURCE_ICAR = "icar"
        const val SOURCE_TORQUE = "torque"
        const val LIGHT_MASK_LEFT = 1
        const val LIGHT_MASK_RIGHT = 1 shl 1
        const val LIGHT_MASK_HAZARD = 1 shl 2
        private const val EXTERIOR_TEMP_MIN_C = -45
        private const val EXTERIOR_TEMP_MAX_C = 65
        private const val RANGE_KM_MIN = 0
        private const val RANGE_KM_MAX = 2_000
        private const val NATIVE_CAN_RECOVERY_GRACE_MS = 15_000L
        private const val NATIVE_CAN_RECOVERY_INTERVAL_MS = 30_000L
        private const val NATIVE_CAN_RECOVERY_MAX_ATTEMPTS = 3
        private const val JANCAR_OUTSIDE_TEMP_UNKNOWN = 255
        private const val JANCAR_TEMP_HIGH_MASK = 0xFF00
        private const val JANCAR_TEMP_HIGH_SHIFT = 8
        private const val JANCAR_TEMP_LOW_MASK = 0xFF
        private const val JANCAR_TEMP_DOT_MASK = 0x40
        private const val JANCAR_TEMP_DOT_SHIFT = 6
        private const val JANCAR_TEMP_HALF_DOT = 2
        private const val JANCAR_TEMP_UNIT_F_FLAG = 1
        private const val JANCAR_TEMP_SIGN_BASE_C = 100
        private const val JANCAR_TEMP_SIGN_BASE_F = 60
        private const val JANCAR_TEMP_HALF_OFFSET = 0.5f
        private const val FAHRENHEIT_FREEZING_POINT = 32f
        private const val CELSIUS_NUMERATOR = 5f
        private const val CELSIUS_DENOMINATOR = 9f
    }
}

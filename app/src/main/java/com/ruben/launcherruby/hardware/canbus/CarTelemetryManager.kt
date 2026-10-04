package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.connection.TelemetrySourceConnectionController
import com.ruben.launcherruby.hardware.canbus.connection.TelemetrySourceConnectionListener
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.policy.CanHealthRecoveryPolicy
import com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducer
import com.ruben.launcherruby.hardware.canbus.state.CanBroadcastTelemetryReducer
import com.ruben.launcherruby.hardware.canbus.state.IcarTelemetryReducer
import com.ruben.launcherruby.hardware.canbus.state.IntentCanTelemetryExtras
import com.ruben.launcherruby.hardware.canbus.state.NativeCanTelemetryReducer
import com.ruben.launcherruby.hardware.canbus.state.TorqueTelemetryParser
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
 *  La prioridad CAN/OBD y los timeouts se delegan en CarTelemetryStateReducer.
 *  RECEIVER_EXPORTED en API 33+ (Android 13).
 */
class CarTelemetryManager(
    context: Context,
    // FIX-C3: ProfilePrefsManager recibido por constructor para compartir la misma
    // instancia que HomeActivity/HomeViewModel. Sin esto, TELEMETRY_SOURCE podría
    // leerse del perfil equivocado tras un cambio rápido de PAPA ↔ RUBEN.
    private val profilePrefs: ProfilePrefsManager
) : TelemetrySourceConnectionListener {

    private val appContext: Context = context.applicationContext
    private val connectionController = TelemetrySourceConnectionController(appContext, this)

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
        // Consumo (L/100km). Fuente integrada aquí: Torque OBD. RePsaProtocol
        // también publica instFuelCont en DashBoardInfo, pero la única captura
        // conservada fue con el coche parado e indicó -0.1 (sentinel); falta
        // comprobarlo en marcha antes de usarlo como fuente. Los PIDs de consumo
        // de Torque son calculados (ff12xx); hash por confirmar con la captura
        // TORQUE_PIDS. NaN = sin dato.
        val instantConsumption:  Float   = UNKNOWN_FLOAT,
        val avgConsumption:      Float   = UNKNOWN_FLOAT,
        // Posición de acelerador (%, PID 0x11) y presión de admisión/MAP (kPa, PID 0x0B).
        // Estándar Mode-01, pero SOLO por OBD-II/Torque (la CAN PSA no los expone) y aún
        // sin confirmar en captura para este vehículo — ver torque_pid_map_and_capture.md.
        // NaN = sin dato, no un cero falso.
        val throttlePosition:    Float   = UNKNOWN_FLOAT,
        val mapPressure:         Float   = UNKNOWN_FLOAT
    )

    data class VehicleSpeedSnapshot(
        val speedKmh: Int,
        val sampledAtMs: Long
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
    // Solo velocidad real: un frame con RPM no debe alargar un viaje con velocidad antigua.
    @Volatile private var lastCanSpeedEventMs: Long = 0L
    // Público para que HomeTelemetryFormatter pueda mostrar "hace Xs"
    // sin inyectar timestamps en CarState (que romperían la igualdad).
    @Volatile var lastObdEventMs: Long = 0L
        private set
    @Volatile private var lastObdSpeedEventMs: Long = 0L

    fun resolvedSpeedSnapshot(): VehicleSpeedSnapshot? =
        resolvedSpeedSnapshot(currentState())

    /** Resolves the supplied emission without observing a newer pending manager state. */
    fun resolvedSpeedSnapshot(state: CarState): VehicleSpeedSnapshot? =
        CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = state,
            source = telemetrySource,
            lastCanDriveEventMs = lastCanDriveEventMs,
            lastObdSpeedEventMs = lastObdSpeedEventMs
        )

    /** Muestra para integración de viaje, fechada por un dato de velocidad efectivo. */
    fun resolvedTripSpeedSnapshot(nowMs: Long): VehicleSpeedSnapshot? =
        CarTelemetryStateReducer.resolveTripSpeedSnapshot(
            state = currentState(),
            source = telemetrySource,
            lastCanSpeedEventMs = lastCanSpeedEventMs,
            lastObdSpeedEventMs = lastObdSpeedEventMs,
            nowMs = nowMs
        )

    @Volatile private var instantConsumptionSample: TorqueTelemetryParser.ConsumptionSample? = null

    data class InstantConsumptionReading(val litersPer100Km: Float, val estimated: Boolean)

    /** Confirmed Torque PID first, otherwise the explicitly experimental passive CAN hypothesis. */
    fun resolvedInstantConsumption(
        nowMs: Long,
        gps: com.ruben.launcherruby.core.safety.SpeedSample?
    ): InstantConsumptionReading? {
        val state = currentState()
        val torqueSample = instantConsumptionSample
        if (allowsTorque() && !state.obdTimedOut) {
            com.ruben.launcherruby.hardware.canbus.state.ExperimentalConsumptionPolicy.confirmed(
                torqueSample?.value ?: Float.NaN, torqueSample?.sampledAtMs ?: 0L, nowMs
            )?.let { return InstantConsumptionReading(it, false) }
        }
        if (!allowsAutoAiCan()) return null
        val native = JancarCanBusClient.state.value
        if (!native.connected) return null
        val vehicle = resolvedTripSpeedSnapshot(nowMs)
        val speed = vehicle?.let { com.ruben.launcherruby.core.safety.SpeedSample(it.speedKmh, it.sampledAtMs) }
            ?: gps?.takeIf { it.sampledAtMs in 1..nowMs && nowMs - it.sampledAtMs <= 2_000L }
            ?: return null
        val estimate = com.ruben.launcherruby.hardware.canbus.state.ExperimentalConsumptionPolicy.estimate(
            native.instantFuelSample, native.lastFuelSampleAtMs, speed.speedKmh, speed.sampledAtMs, nowMs
        ) ?: return null
        return InstantConsumptionReading(estimate, true)
    }

    // Throttle del volcado de PIDs al registro CAN. Solo lo toca receiverThread.
    private var lastTorqueSessionLogMs: Long = 0L

    // FIX-MODO-BUSQUEDA: activable en campo sin recompilar via:
    // adb shell setprop log.tag.BBird_Sniffer D
    private val MODO_BUSQUEDA: Boolean
        get() = Log.isLoggable("BBird_Sniffer", Log.DEBUG)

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

    fun refreshTelemetrySource() {
        val refreshed = normalizeTelemetrySource(
            profilePrefs.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE)
        )
        cachedTelemetrySource = refreshed
        cachedTelemetrySourceTimeMs = android.os.SystemClock.elapsedRealtime()

        val current = currentState()
        val resolved = CarTelemetryStateReducer.resolvePriorities(current, refreshed)
        if (resolved != current) emitCoalesced(resolved)
    }

    private fun currentState(): CarState =
        synchronized(stateLock) { pendingState ?: _state.value }

    private fun emitCoalesced(newState: CarState) {
        synchronized(stateLock) {
            pendingState = newState
            if (emitJob?.isActive == true) return
            emitJob = scope.launch {
                delay(EMIT_FRAME_MS)
                synchronized(stateLock) {
                    pendingState?.let { next ->
                        pendingState = null
                        if (_state.value != next) _state.value = next
                    }
                }
            }
        }
    }

    override fun onCarIntent(intent: Intent) {
        val action = intent.action ?: return
        if (MODO_BUSQUEDA) snifferDump(action, intent.extras)
        when {
            action.endsWith("hvacinfo") -> procesarHvac(intent)
            else -> procesarCarinfo(intent)
        }
    }

    override fun onTorqueIntent(intent: Intent) {
        procesarTorque(intent)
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
            val name = TorqueTelemetryParser.nameFor(key) ?: "?"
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

    private fun procesarCarinfo(intent: Intent) {
        if (telemetrySource != SOURCE_AUTO) return
        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        // FIX-TIMESTAMP-DUAL: escribir el campo @Volatile (fuente del watchdog).
        lastCanEventMs = now
        lastCanDriveEventMs = now
        val extras = IntentCanTelemetryExtras(intent)
        if (CanBroadcastTelemetryReducer.hasSpeedSample(extras)) lastCanSpeedEventMs = now
        val parsed = CanBroadcastTelemetryReducer.reduceCarInfo(
            old,
            extras
        )
        val new = CarTelemetryStateReducer.resolvePriorities(parsed, telemetrySource)
        if (new != old) emitCoalesced(new)
    }

    private fun procesarHvac(intent: Intent) {
        if (telemetrySource != SOURCE_AUTO) return
        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        // FIX-TIMESTAMP-DUAL: escribir el campo @Volatile.
        lastCanEventMs = now
        val parsed = CanBroadcastTelemetryReducer.reduceHvac(
            old,
            IntentCanTelemetryExtras(intent)
        )
        val new = CarTelemetryStateReducer.resolvePriorities(parsed, telemetrySource)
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
        if (TorqueTelemetryParser.hasSpeedSample(keys, values)) {
            lastObdSpeedEventMs = now
        }
        TorqueTelemetryParser.consumptionSample(keys, values, now)?.let { instantConsumptionSample = it }
        val new = TorqueTelemetryParser.apply(old, keys, values)
        val resolved = CarTelemetryStateReducer.resolvePriorities(new, telemetrySource)
        if (resolved != old) emitCoalesced(resolved)
    }

    fun registrar() {
        synchronized(receiverLock) {
            if (receptorRegistrado) return
            if (!scope.isActive) scope = CoroutineScope(DispatcherProvider.default + SupervisorJob())
            refreshTelemetrySource()
            reconcileTelemetryFreshness(android.os.SystemClock.elapsedRealtime())
            try {
                connectionController.start()
            } catch (e: Exception) {
                stopTelemetryWork()
                throw e
            }
            receptorRegistrado = true
            val old = currentState()
            val initial = old.copy(torqueInstalled = isTorqueInstalled())
            if (initial != old) emitCoalesced(initial)
        }
    }

    /**
     * Reconciles the retained snapshot before reconnecting its sources.
     *
     * Home's ViewModel survives while the Activity is stopped, so the StateFlow can still
     * contain the last sample when registration resumes. Use the same watchdog policy here,
     * synchronously, and consume any coalesced source-refresh state before publishing. The
     * state lock also prevents a refresh job that was already waiting to publish from writing
     * its older snapshot after this boundary.
     */
    private fun reconcileTelemetryFreshness(nowMs: Long) {
        synchronized(stateLock) {
            val old = pendingState ?: _state.value
            val reconciled = applyTelemetryTimeouts(old, nowMs)
            pendingState = null
            emitJob?.cancel()
            emitJob = null
            if (_state.value != reconciled) _state.value = reconciled
        }
    }

    private fun applyTelemetryTimeouts(state: CarState, nowMs: Long): CarState =
        CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = telemetrySource,
            nowMs = nowMs,
            lastCanEventMs = lastCanEventMs,
            lastCanDriveEventMs = lastCanDriveEventMs,
            lastObdEventMs = lastObdEventMs,
            timeoutMs = SOURCE_TIMEOUT_MS,
            lastObdSpeedEventMs = lastObdSpeedEventMs
        )

    private fun isTorqueInstalled(): Boolean =
        appContext.packageManager.getLaunchIntentForPackage(TORQUE_PACKAGE) != null



    fun desregistrar() {
        synchronized(receiverLock) {
            if (!receptorRegistrado) return
            receptorRegistrado = false
            stopTelemetryWork()
        }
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
        connectionController.stop()
        nativeCanRecoveryPolicy.reset()
    }

    override fun onNativeCanState(state: JancarCanBusClient.NativeCanState) {
        procesarCanbusNativo(state)
    }

    private fun procesarCanbusNativo(nativeState: JancarCanBusClient.NativeCanState) {
        if (!allowsAutoAiCan()) return
        val now = android.os.SystemClock.elapsedRealtime()
        nativeCanRecoveryPolicy.observeConnection(nativeState.connected, now)
        if (!nativeState.connected) return
        if (nativeState.lastDashboardAtMs <= 0L) return

        val old = currentState()
        val reduction = NativeCanTelemetryReducer.reduce(old, nativeState) ?: return
        nativeCanRecoveryPolicy.observeUsefulData(now)

        lastCanEventMs = now
        if (reduction.hasDriveData) lastCanDriveEventMs = now
        if (nativeState.lastSpeedAtMs > lastCanSpeedEventMs) {
            lastCanSpeedEventMs = nativeState.lastSpeedAtMs
        }

        val new = CarTelemetryStateReducer.resolvePriorities(reduction.state, telemetrySource)

        if (new != old) emitCoalesced(new)
    }

    override fun onCarServiceState(state: JancarCarServiceClient.CarServiceState) {
        procesarJancarCarService(state)
    }

    private fun procesarJancarCarService(carServiceState: JancarCarServiceClient.CarServiceState) {
        if (!allowsIcar()) return
        if (carServiceState.lastSampleAtMs <= 0L) return

        val old = currentState()
        val now = android.os.SystemClock.elapsedRealtime()
        val reduction = IcarTelemetryReducer.reduce(old, carServiceState) ?: return

        if (reduction.refreshesCanHealth) lastCanEventMs = now
        if (reduction.hasDriveData) lastCanDriveEventMs = now
        if (carServiceState.lastSpeedAtMs > lastCanSpeedEventMs) {
            lastCanSpeedEventMs = carServiceState.lastSpeedAtMs
        }

        val new = CarTelemetryStateReducer.resolvePriorities(reduction.state, telemetrySource)

        if (new != old) emitCoalesced(new)
    }

    override fun onWatchdogTick(nowMs: Long) {
        val old = currentState()
        checkNativeCanHealth(nowMs)
        val new = applyTelemetryTimeouts(old, nowMs)
        if (new != old) emitCoalesced(new)
    }

    private fun checkNativeCanHealth(nowMs: Long) {
        if (!allowsAutoAiCan()) return
        val recovery = nativeCanRecoveryPolicy.nextRecovery(nowMs) ?: return
        JancarCanBusClient.requestPassiveRecovery(
            reason = "connected_without_useful_dashboard_data",
            attempt = recovery.attempt
        )
    }

    private fun allowsTorque(): Boolean =
        telemetrySource.let { it == SOURCE_AUTO || it == SOURCE_TORQUE }

    private fun allowsAutoAiCan(): Boolean =
        telemetrySource.let { it == SOURCE_AUTO || it == SOURCE_AUTOAI }

    private fun allowsIcar(): Boolean =
        telemetrySource.let { it == SOURCE_AUTO || it == SOURCE_ICAR }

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
        private const val NATIVE_CAN_RECOVERY_GRACE_MS = 15_000L
        private const val NATIVE_CAN_RECOVERY_INTERVAL_MS = 30_000L
        private const val NATIVE_CAN_RECOVERY_MAX_ATTEMPTS = 3
    }
}

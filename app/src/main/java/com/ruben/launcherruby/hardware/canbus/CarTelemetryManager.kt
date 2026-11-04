package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducer.TelemetryClocks
import com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducer.FallbackSensors
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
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
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionPolicy
import com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionResolution
import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collect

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
 *         updateState (hasta 40ms). Solución: los campos @Volatile son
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
 *  updateState: coalescencia a 40ms para evitar flood de StateFlow.
 *  La prioridad CAN/OBD y los timeouts se delegan en CarTelemetryStateReducer.
 *  RECEIVER_EXPORTED en API 33+ (Android 13).
 */
class CarTelemetryManager(
    context: Context,
    // FIX-C3: ProfilePrefsManager recibido por constructor para compartir la misma
    // instancia que HomeActivity/HomeViewModel. Sin esto, TELEMETRY_SOURCE podría
    // leerse del perfil equivocado tras un cambio rápido de PAPA ↔ RUBEN.
    private val profilePrefs: ProfilePrefsManager,
    private val elapsedRealtime: () -> Long = android.os.SystemClock::elapsedRealtime
) : TelemetrySourceConnectionListener {

    private val appContext: Context = context.applicationContext
    private val connectionController = TelemetrySourceConnectionController(appContext, this)

    data class CarState(
        val lucesEncendidas:     Int     = UNKNOWN_INT,
        val lucesLargasActivas:  Int     = UNKNOWN_INT,
        val frenoActivo:         Int     = UNKNOWN_INT,
        val temperaturaExterior: Int     = UNKNOWN_INT,
        val nativeAmbientAtMs: Long = 0L,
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
        // Contratos Torque: la CAN PSA no las expone. El soporte físico de cada
        // PID en la combinación radio/adaptador/ECU sigue pendiente de captura.
        val intakeTemp:          Int     = UNKNOWN_INT,
        val oilTemp:             Int     = UNKNOWN_INT,
        // Campos anteriores conservados para los consumidores; sin productor Torque
        // hasta confirmar identidad/unidad. El resolver usa Raise PSA por separado.
        // NaN = sin dato; la precisión física de Raise sigue sin validar.
        val instantConsumption:  Float   = UNKNOWN_FLOAT,
        val avgConsumption:      Float   = UNKNOWN_FLOAT,
        // Posición de acelerador (%, PID 0x11) y presión de admisión/MAP (kPa, PID 0x0B).
        // Estándar Mode-01, pero SOLO por OBD-II/Torque (la CAN PSA no los expone) y aún
        // sin confirmar en captura para este vehículo — ver torque_pid_map_and_capture.md.
        // NaN = sin dato, no un cero falso.
        val throttlePosition:    Float   = UNKNOWN_FLOAT,
        val mapPressure:         Float   = UNKNOWN_FLOAT,
        val telemetrySourceRevision: Long = 0L,
        // Display availability expires independently of retained trip/source values.
        val speedKmh: Int? = null
    )

    data class VehicleSpeedSnapshot(
        val speedKmh: Int,
        val sampledAtMs: Long
    )

    private val _state = MutableStateFlow(CarState())
    val state: StateFlow<CarState> = _state.asStateFlow()
    // FIX-C3: profilePrefs ahora es parámetro del constructor (ver firma de clase).

    private var scope = CoroutineScope(DispatcherProvider.computation + SupervisorJob())
    @Volatile private var powerSuspended = false
    private var observedPowerRevision: Long? = null
    private var minimumSampleAtMs = 0L
    private var receptorRegistrado = false
    private val receiverLock = Any()
    private val stateLock = Any()
    private var pendingState: CarState? = null
    private var telemetrySourceRevision = 0L
    private var emitJob: Job? = null
    private var speedExpiryJob: Job? = null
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
    // Solo velocidad real: un frame con RPM no debe alargar un viaje con velocidad antigua.
    @Volatile private var lastCanSpeedEventMs: Long = 0L
    @Volatile private var lastCanRpmEventMs: Long = 0L
    // Público para que HomeTelemetryFormatter pueda mostrar "hace Xs"
    // sin inyectar timestamps en CarState (que romperían la igualdad).
    @Volatile var lastObdEventMs: Long = 0L
        private set
    @Volatile private var lastObdSpeedEventMs: Long = 0L
    @Volatile private var lastObdRpmEventMs: Long = 0L
    @Volatile private var lastObdSignalTimes: Map<String, Long> = emptyMap()

    fun resolvedSpeedSnapshot(): VehicleSpeedSnapshot? = synchronized(stateLock) {
        refreshTelemetrySourceIfStale()
        resolvedSpeedSnapshot(pendingState ?: _state.value)
    }

    /** Resolves the supplied emission without observing a newer pending manager state. */
    fun resolvedSpeedSnapshot(state: CarState): VehicleSpeedSnapshot? = synchronized(stateLock) {
        val source = telemetrySource
        if (state.telemetrySourceRevision != telemetrySourceRevision) return@synchronized null
        CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = state,
            source = source,
            lastCanSpeedEventMs = lastCanSpeedEventMs,
            lastObdSpeedEventMs = lastObdSpeedEventMs,
            nowMs = elapsedRealtime()
        )
    }

    /** Muestra para integración de viaje, fechada por un dato de velocidad efectivo. */
    fun resolvedTripSpeedSnapshot(nowMs: Long): VehicleSpeedSnapshot? = synchronized(stateLock) {
        val source = telemetrySource
        CarTelemetryStateReducer.resolveTripSpeedSnapshot(
            state = currentState(),
            source = source,
            lastCanSpeedEventMs = lastCanSpeedEventMs,
            lastObdSpeedEventMs = lastObdSpeedEventMs,
            nowMs = nowMs
        )
    }

    private val averageHistory = com.ruben.launcherruby.hardware.canbus.state.AverageConsumptionHistory(appContext)
    val averageConsumption get() = averageHistory.reading?.let {
        if (powerSuspended || elapsedRealtime() - averageHistory.readingElapsedMs !in 0..5_000L) it.copy(historical = true) else it
    }
    private var averageSampleJob: Job? = null

    fun sampleAverageConsumption(nowMs: Long, gpsSpeedKmh: Double?, gpsAtMs: Long): Unit = synchronized(stateLock) {
        if (powerSuspended) return
        if (averageSampleJob?.isActive == true) return
        val instant = resolvedInstantConsumption(nowMs).reading
        val speed = resolvedTripSpeedSnapshot(nowMs)?.speedKmh?.toDouble()
            ?: gpsSpeedKmh?.takeIf { gpsAtMs > 0 && nowMs - gpsAtMs in 0..2_000L }
        averageSampleJob = scope.launch(DispatcherProvider.io) {
            averageHistory.update(nowMs, System.currentTimeMillis(), instant, speed)
        }
    }

    private val consumptionLogGate = ChangedOrHeartbeatGate(10_000L)

    /** Direct Raise PSA units; candidate Torque fuel hashes have no confirmed contract. */
    fun resolvedInstantConsumption(nowMs: Long): InstantConsumptionResolution {
        val source = telemetrySource
        val result = InstantConsumptionPolicy.resolve(
            nowMs, source == SOURCE_AUTO || source == SOURCE_TORQUE,
            source == SOURCE_AUTO || source == SOURCE_AUTOAI, JancarCanBusClient.state.value
        )
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val signature = result.toDiagnosticLog()
            val decision = consumptionLogGate.evaluate("${CanBusDiagnosticLogger.activeSessionToken} $signature", nowMs)
            if (decision.shouldLog) CanBusDiagnosticLogger.log(
                "CONSUMPTION_RESOLUTION $signature displayConsumption=${result.reading?.litersPer100Km ?: "--"} " +
                    "consumptionUnit=L/100km suppressed=${decision.suppressed}"
            )
        } else consumptionLogGate.reset()
        return result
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
        get() = synchronized(stateLock) {
            refreshTelemetrySourceIfStale()
            cachedTelemetrySource
        }

    private fun refreshTelemetrySourceIfStale() {
        if (elapsedRealtime() - cachedTelemetrySourceTimeMs > 2_000L) {
            refreshTelemetrySource()
        }
    }

    fun refreshTelemetrySource() = synchronized(stateLock) {
        val refreshed = normalizeTelemetrySource(
            profilePrefs.getString(Prefs.Key.TELEMETRY_SOURCE, Prefs.Default.TELEMETRY_SOURCE)
        )
        val changed = cachedTelemetrySource != refreshed
        val now = elapsedRealtime()
        cachedTelemetrySource = refreshed
        cachedTelemetrySourceTimeMs = now
        if (changed) telemetrySourceRevision++
        updateState { old ->
            var current = old.copy(telemetrySourceRevision = telemetrySourceRevision)
            if (changed) {
                // CAN slots merge multiple backends, so a source switch must drop their old ownership.
                lastCanEventMs = 0L
                lastCanSpeedEventMs = 0L
                lastCanRpmEventMs = 0L
                nativeCanRecoveryPolicy.reset()
                current = CarTelemetryStateReducer.clearCanTelemetry(current)
                if (!allowsTorque(refreshed)) {
                    lastObdEventMs = 0L
                    lastObdSpeedEventMs = 0L
                    lastObdRpmEventMs = 0L
                    lastObdSignalTimes = emptyMap()
                    current = CarTelemetryStateReducer.clearObdTelemetry(current)
                }
            }
            applyTelemetryTimeouts(current, now)
        }
        if (changed) {
            procesarCanbusNativo(JancarCanBusClient.state.value)
            procesarJancarCarService(JancarCarServiceClient.state.value)
        }
    }

    private fun currentState(): CarState =
        synchronized(stateLock) { pendingState ?: _state.value }

    private fun updateState(reduce: (CarState) -> CarState) {
        synchronized(stateLock) {
            if (!scope.isActive || powerSuspended) return
            val current = pendingState ?: _state.value
            val reduced = reduce(current)
            val now = elapsedRealtime()
            val speed = CarTelemetryStateReducer.resolveSpeedSnapshot(
                reduced, cachedTelemetrySource, lastCanSpeedEventMs, lastObdSpeedEventMs, now
            )
            CarTelemetryStateReducer.resolveTripSpeedSnapshot(
                reduced, cachedTelemetrySource, lastCanSpeedEventMs, lastObdSpeedEventMs, now
            )?.let { DrivingActionSignals.updateVehicle(it.speedKmh, it.sampledAtMs) }
            if (speed != null) scheduleSpeedExpiry(speed, now)
            val next = reduced.copy(speedKmh = speed?.speedKmh)
            if (next == current) return
            pendingState = next
            if (emitJob?.isActive == true) return
            emitJob = scope.launch {
                delay(EMIT_FRAME_MS)
                synchronized(stateLock) {
                    if (emitJob !== coroutineContext[Job]) return@launch
                    emitJob = null
                    pendingState?.let { next ->
                        pendingState = null
                        if (_state.value != next) _state.value = next
                    }
                }
            }
        }
    }

    private fun scheduleSpeedExpiry(sample: VehicleSpeedSnapshot, nowMs: Long) {
        if (speedExpiryJob?.isActive == true) return
        speedExpiryJob = scope.launch(start = CoroutineStart.LAZY) {
            var remaining = sample.sampledAtMs + CarTelemetryStateReducer.SPEED_MAX_AGE_MS + 1L - nowMs
            while (isActive) {
                delay(remaining.coerceAtLeast(1L))
                synchronized(stateLock) {
                    if (!isActive) return@launch
                    updateState { it }
                    val now = elapsedRealtime()
                    val current = pendingState ?: _state.value
                    val latest = CarTelemetryStateReducer.resolveSpeedSnapshot(
                        current, cachedTelemetrySource, lastCanSpeedEventMs, lastObdSpeedEventMs, now
                    )
                    if (latest == null) {
                        speedExpiryJob = null
                        return@launch
                    }
                    remaining = latest.sampledAtMs + CarTelemetryStateReducer.SPEED_MAX_AGE_MS + 1L - now
                }
            }
        }
        speedExpiryJob?.start()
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
        if (!profilePrefs.getBoolean(Prefs.Key.OBD_ENABLED, Prefs.Default.OBD_ENABLED)) return
        val now = elapsedRealtime()
        if (now - lastTorqueSessionLogMs < TORQUE_SESSION_LOG_INTERVAL_MS) return
        lastTorqueSessionLogMs = now
        val sb = StringBuilder("TORQUE_PIDS n=").append(count)
        for (i in 0 until count) {
            sb.append(' ').append(keys[i]).append('=').append(values[i])
        }
        CanBusDiagnosticLogger.logObd(sb.toString())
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
        val now = elapsedRealtime()
        val extras = IntentCanTelemetryExtras(intent)
        val speed = CanBroadcastTelemetryReducer.speedSample(extras)
        val rpm = CanBroadcastTelemetryReducer.rpmSample(extras)
        updateState { old ->
            if (now < minimumSampleAtMs || cachedTelemetrySource != SOURCE_AUTO) return@updateState old
            lastCanEventMs = now
            if (speed != null) lastCanSpeedEventMs = now
            if (rpm != null) lastCanRpmEventMs = now
            CarTelemetryStateReducer.resolvePriorities(
                CanBroadcastTelemetryReducer.reduceCarInfo(old, extras, speed = speed, rpm = rpm), cachedTelemetrySource
            )
        }
    }

    private fun procesarHvac(intent: Intent) {
        if (telemetrySource != SOURCE_AUTO) return
        val now = elapsedRealtime()
        val extras = IntentCanTelemetryExtras(intent)
        updateState { old ->
            if (now < minimumSampleAtMs || cachedTelemetrySource != SOURCE_AUTO) return@updateState old
            lastCanEventMs = now
            CarTelemetryStateReducer.resolvePriorities(
                CanBroadcastTelemetryReducer.reduceHvac(old, extras), cachedTelemetrySource
            )
        }
    }

    private fun procesarTorque(intent: Intent) {
        if (!allowsTorque()) return
        val keys = intent.getStringArrayExtra("keys") ?: return
        val values = intent.getFloatArrayExtra("values") ?: return
        if (!TorqueTelemetryParser.acceptsPacket(keys, values)) return
        val count = keys.size
        if (MODO_BUSQUEDA) snifferDumpTorque(keys, values, count)
        logTorquePidsToSession(keys, values, count)
        val now = elapsedRealtime()
        updateState { old ->
            if (now < minimumSampleAtMs || !allowsTorque(cachedTelemetrySource)) return@updateState old
            val parsed = TorqueTelemetryParser.parse(old, keys, values)
            if (parsed.signals.isEmpty()) return@updateState old
            lastObdEventMs = now
            lastObdSignalTimes = lastObdSignalTimes + parsed.signals.associateWith { now }
            if ("SPEED" in parsed.signals) lastObdSpeedEventMs = now
            if ("RPM" in parsed.signals) lastObdRpmEventMs = now
            CarTelemetryStateReducer.resolvePriorities(
                parsed.state, cachedTelemetrySource
            )
        }
    }

    fun registrar() {
        synchronized(receiverLock) {
            if (receptorRegistrado) return
            if (!scope.isActive) scope = CoroutineScope(DispatcherProvider.computation + SupervisorJob())
            val power = JancarMcuEventMonitor.state.value
            powerSuspended = !power.powerAwake
            if (powerSuspended || observedPowerRevision?.let { it != power.powerRevision } == true) {
                clearTelemetryState()
            }
            observedPowerRevision = power.powerRevision
            refreshTelemetrySource()
            reconcileTelemetryFreshness(elapsedRealtime())
            try {
                if (!powerSuspended) connectionController.start()
            } catch (e: Exception) {
                stopTelemetryWork()
                throw e
            }
            receptorRegistrado = true
            val torqueInstalled = isTorqueInstalled()
            updateState { it.copy(torqueInstalled = torqueInstalled) }
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                var previous = power.powerAwake to power.powerRevision
                JancarMcuEventMonitor.state.map { it.powerAwake to it.powerRevision }
                    .distinctUntilChanged().collect { current ->
                        if (current == previous) return@collect
                        previous = current
                        onPowerChanged(current.first, current.second)
                    }
            }
        }
    }

    private fun onPowerChanged(awake: Boolean, revision: Long) = synchronized(receiverLock) {
        if (!receptorRegistrado) return@synchronized
        powerSuspended = true
        observedPowerRevision = revision
        stopTelemetryWork(cancelScope = false)
        clearTelemetryState()
        powerSuspended = !awake
        if (awake) {
            refreshTelemetrySource()
            reconcileTelemetryFreshness(elapsedRealtime())
            runCatching { connectionController.start() }.onFailure {
                Log.w("CarTelemetryManager", "Telemetry registration failed after wake", it)
            }
        }
    }

    private fun clearTelemetryState() = synchronized(stateLock) {
        minimumSampleAtMs = elapsedRealtime()
        telemetrySourceRevision++
        lastCanEventMs = 0L
        lastCanSpeedEventMs = 0L
        lastCanRpmEventMs = 0L
        lastObdEventMs = 0L
        lastObdSpeedEventMs = 0L
        lastObdRpmEventMs = 0L
        lastObdSignalTimes = emptyMap()
        pendingState = null
        _state.value = CarTelemetryStateReducer.resolvePriorities(
            CarTelemetryStateReducer.clearObdTelemetry(CarTelemetryStateReducer.clearCanTelemetry(_state.value)),
            cachedTelemetrySource
        ).copy(speedKmh = null, telemetrySourceRevision = telemetrySourceRevision)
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

    private fun applyTelemetryTimeouts(state: CarState, nowMs: Long): CarState = run {
        val source = cachedTelemetrySource
        discardSharedObdClocksWhenTorqueDisabled(source)
        val native = JancarCanBusClient.state.value
        val icar = JancarCarServiceClient.state.value
        CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = source,
            nowMs = nowMs,
            clocks = TelemetryClocks(
                canEventMs = lastCanEventMs,
                canSpeedEventMs = lastCanSpeedEventMs,
                canRpmEventMs = lastCanRpmEventMs,
                obdEventMs = lastObdEventMs,
                obdSpeedEventMs = lastObdSpeedEventMs,
                obdRpmEventMs = lastObdRpmEventMs,
                obdSignalTimes = lastObdSignalTimes
            ),
            timeoutMs = SOURCE_TIMEOUT_MS,
            fallbacks = FallbackSensors(
                canCoolant = native.coolantTemp,
                canCoolantAtMs = native.lastCoolantAtMs,
                icarBattery = icar.batteryVoltage,
                icarBatteryAtMs = icar.lastBatteryAtMs
            )
        )
    }

    /** Shared OBD values are discarded outside Torque modes, so their clocks cannot regain ownership. */
    private fun discardSharedObdClocksWhenTorqueDisabled(source: String) {
        if (allowsTorque(source)) return
        val clocks = lastObdSignalTimes
        if (!clocks.containsKey("COOLANT") && !clocks.containsKey("VOLTAGE")) return
        lastObdSignalTimes = HashMap(clocks).also {
            it.remove("COOLANT")
            it.remove("VOLTAGE")
        }
    }

    private fun isObdSignalFresh(name: String, nowMs: Long): Boolean =
        allowsTorque(cachedTelemetrySource) && (lastObdSignalTimes[name] ?: 0L).let { sampledAtMs ->
            sampledAtMs in 1..nowMs && nowMs - sampledAtMs < SOURCE_TIMEOUT_MS
        }

    private fun isTorqueInstalled(): Boolean =
        appContext.packageManager.getLaunchIntentForPackage(TORQUE_PACKAGE) != null



    fun desregistrar() {
        synchronized(receiverLock) {
            if (!receptorRegistrado) return
            receptorRegistrado = false
            stopTelemetryWork()
        }
    }

    private fun stopTelemetryWork(cancelScope: Boolean = true) {
        if (cancelScope) scope.cancel()
        synchronized(stateLock) {
            emitJob?.cancel()
            speedExpiryJob?.cancel()
            averageSampleJob?.cancel()
            pendingState = null
            emitJob = null
            speedExpiryJob = null
            averageSampleJob = null
        }
        connectionController.stop()
        nativeCanRecoveryPolicy.reset()
    }

    override fun onNativeCanState(state: JancarCanBusClient.NativeCanState) {
        procesarCanbusNativo(state)
    }

    private fun procesarCanbusNativo(nativeState: JancarCanBusClient.NativeCanState) {
        if (!allowsAutoAiCan()) return
        updateState { old ->
            if (cachedTelemetrySource != SOURCE_AUTO && cachedTelemetrySource != SOURCE_AUTOAI) return@updateState old
            val now = elapsedRealtime()
            nativeCanRecoveryPolicy.observeConnection(nativeState.connected, now)
            if (!nativeState.connected || nativeState.lastDashboardAtMs < minimumSampleAtMs ||
                !CarTelemetryStateReducer.isFreshSample(nativeState.lastDashboardAtMs, now, SOURCE_TIMEOUT_MS)) return@updateState old
            val speedAccepted = acceptsDriveSample(nativeState.speed, nativeState.lastSpeedAtMs, lastCanSpeedEventMs, now)
            val rpmAccepted = acceptsDriveSample(nativeState.rpm, nativeState.lastRpmAtMs, lastCanRpmEventMs, now)
            val reduction = NativeCanTelemetryReducer.reduce(
                old,
                nativeState,
                obdCoolantFresh = isObdSignalFresh("COOLANT", now),
                acceptSpeed = speedAccepted,
                acceptRpm = rpmAccepted,
                acceptAmbient = CarTelemetryStateReducer.isFreshSample(nativeState.lastAmbientAtMs, now, SOURCE_TIMEOUT_MS)
            ) ?: return@updateState old
            nativeCanRecoveryPolicy.observeUsefulData(nativeState.lastDashboardAtMs)
            lastCanEventMs = maxOf(lastCanEventMs, nativeState.lastDashboardAtMs)
            if (speedAccepted) lastCanSpeedEventMs = nativeState.lastSpeedAtMs
            if (rpmAccepted) lastCanRpmEventMs = nativeState.lastRpmAtMs
            applyTelemetryTimeouts(reduction.state, now)
        }
    }

    override fun onCarServiceState(state: JancarCarServiceClient.CarServiceState) {
        procesarJancarCarService(state)
    }

    private fun procesarJancarCarService(carServiceState: JancarCarServiceClient.CarServiceState) {
        if (!allowsIcar()) return
        updateState { old ->
            if (cachedTelemetrySource != SOURCE_AUTO && cachedTelemetrySource != SOURCE_ICAR) return@updateState old
            val now = elapsedRealtime()
            if (!carServiceState.connected || carServiceState.lastSampleAtMs < minimumSampleAtMs ||
                !CarTelemetryStateReducer.isFreshSample(carServiceState.lastSampleAtMs, now, SOURCE_TIMEOUT_MS)) return@updateState old
            val speedAccepted = acceptsDriveSample(carServiceState.speed, carServiceState.lastSpeedAtMs, lastCanSpeedEventMs, now)
            val rpmAccepted = acceptsDriveSample(carServiceState.rpm, carServiceState.lastRpmAtMs, lastCanRpmEventMs, now)
            val reduction = IcarTelemetryReducer.reduce(
                old,
                carServiceState,
                obdVoltageFresh = isObdSignalFresh("VOLTAGE", now),
                acceptSpeed = speedAccepted,
                acceptRpm = rpmAccepted
            ) ?: return@updateState old
            if (reduction.refreshesCanHealth) lastCanEventMs = maxOf(lastCanEventMs, carServiceState.lastSampleAtMs)
            if (speedAccepted) lastCanSpeedEventMs = carServiceState.lastSpeedAtMs
            if (rpmAccepted) lastCanRpmEventMs = carServiceState.lastRpmAtMs
            applyTelemetryTimeouts(reduction.state, now)
        }
    }

    private fun acceptsDriveSample(value: Int, sampledAtMs: Long, acceptedAtMs: Long, nowMs: Long): Boolean =
        value >= 0 && sampledAtMs >= maxOf(acceptedAtMs, minimumSampleAtMs) &&
            CarTelemetryStateReducer.isFreshSample(sampledAtMs, nowMs, SOURCE_TIMEOUT_MS)

    override fun onWatchdogTick(nowMs: Long) = synchronized(stateLock) {
        refreshTelemetrySourceIfStale()
        updateState {
            checkNativeCanHealth(nowMs)
            applyTelemetryTimeouts(it, nowMs)
        }
    }

    private fun checkNativeCanHealth(nowMs: Long) {
        if (cachedTelemetrySource != SOURCE_AUTO && cachedTelemetrySource != SOURCE_AUTOAI) return
        val recovery = nativeCanRecoveryPolicy.nextRecovery(nowMs) ?: return
        JancarCanBusClient.requestPassiveRecovery(
            reason = "connected_without_useful_dashboard_data",
            attempt = recovery.attempt
        )
    }

    private fun allowsTorque(): Boolean = allowsTorque(telemetrySource)

    private fun allowsTorque(source: String): Boolean =
        source == SOURCE_AUTO || source == SOURCE_TORQUE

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

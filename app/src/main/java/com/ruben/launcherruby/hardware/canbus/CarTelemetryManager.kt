package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducer.TelemetryClocks
import com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducer.FallbackSensors
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.diagnostics.HvacSetpoint
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.connection.TelemetrySourceConnectionController
import com.ruben.launcherruby.hardware.canbus.connection.TelemetrySourceConnectionListener
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.policy.CanHealthRecoveryPolicy
import com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducer
import com.ruben.launcherruby.hardware.canbus.state.CanBroadcastTelemetryReducer
import com.ruben.launcherruby.hardware.canbus.state.CanTelemetryExtras
import com.ruben.launcherruby.hardware.canbus.state.IcarTelemetryReducer
import com.ruben.launcherruby.hardware.canbus.state.NativeCanTelemetryReducer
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

/** Reconciles live OEM telemetry. Explicit OBD diagnostic probes have their own lifecycle. */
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
        val canRpm:              Int     = UNKNOWN_INT,
        val canSpeed:            Int     = UNKNOWN_INT,
        val canTimedOut:         Boolean       = true,
        val everReceivedCan: Boolean = false,
        val tempHvacConductor:   Float   = UNKNOWN_FLOAT,

        val coolantTemp: Int = UNKNOWN_INT,
        val batteryVoltage: Float = UNKNOWN_FLOAT,
        val telemetrySourceRevision: Long = 0L,
        // Display availability expires independently of retained trip/source values.
        val speedKmh: Int? = null,
        val driverHvacSetpoint: HvacSetpoint? = null,
        // Zero when a broadcast or AutoAI supplied the displayed value.
        val icarDoorAtMs: Long = 0L,
        val icarHeadlightAtMs: Long = 0L,
        val icarAmbientAtMs: Long = 0L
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

    fun resolvedSpeedSnapshot(): VehicleSpeedSnapshot? = synchronized(stateLock) {
        refreshTelemetrySourceIfStale()
        resolveSpeedSnapshotLocked(pendingState ?: _state.value)
    }

    /** Resolves the supplied emission without observing a newer pending manager state. */
    fun resolvedSpeedSnapshot(state: CarState): VehicleSpeedSnapshot? = synchronized(stateLock) {
        refreshTelemetrySourceIfStale()
        resolveSpeedSnapshotLocked(state)
    }

    private fun resolveSpeedSnapshotLocked(state: CarState): VehicleSpeedSnapshot? {
        if (state.telemetrySourceRevision != telemetrySourceRevision) return null
        return CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = state,
            lastCanSpeedEventMs = lastCanSpeedEventMs,
            nowMs = elapsedRealtime()
        )
    }

    /** Muestra para integración de viaje, fechada por un dato de velocidad efectivo. */
    fun resolvedTripSpeedSnapshot(nowMs: Long): VehicleSpeedSnapshot? = synchronized(stateLock) {
        refreshTelemetrySourceIfStale()
        CarTelemetryStateReducer.resolveTripSpeedSnapshot(
            state = currentState(),
            lastCanSpeedEventMs = lastCanSpeedEventMs,
            nowMs = nowMs
        )
    }

    private val averageHistory = com.ruben.launcherruby.hardware.canbus.state.AverageConsumptionHistory(appContext)
    val averageConsumption get() = averageHistory.reading?.let {
        if (powerSuspended || averageHistory.isStale(elapsedRealtime())) it.copy(historical = true) else it
    }
    private var averageSampleJob: Job? = null
    private val averageLogGate = ChangedOrHeartbeatGate(5_000L)

    fun sampleAverageConsumption(
        nowMs: Long,
        gpsSpeedKmh: Double?,
        gpsAtMs: Long,
        obdSpeedKmh: Double? = null
    ) {
        synchronized(stateLock) {
            if (powerSuspended) return
            if (averageSampleJob?.isActive == true) return
            val instant = resolveInstantConsumptionLocked(nowMs)
            val speed = resolvedFuelSpeedLocked(nowMs, gpsSpeedKmh, gpsAtMs, obdSpeedKmh)
            val epoch = averageHistory.sampleEpoch
            val obdSession = com.ruben.launcherruby.hardware.obd.ObdDiagnosticRecording.sessionId
            averageSampleJob = scope.launch(DispatcherProvider.io) {
                averageHistory.update(nowMs, System.currentTimeMillis(), instant.reading, speed, epoch)
                if (obdSession != null && averageLogGate.evaluate(obdSession, nowMs).shouldLog) {
                    com.ruben.launcherruby.hardware.obd.ObdDiagnosticRecording.log(
                        obdSession, "FUEL_AVERAGE_DISPLAY sampleElapsedMs=$nowMs ${averageHistory.diagnosticSnapshot()}"
                    )
                }
            }
        }
    }

    private val consumptionLogGate = ChangedOrHeartbeatGate(10_000L)

    /** Resolves the latest Raise PSA reading for consumers that need the raw sample. */
    fun resolvedInstantConsumption(nowMs: Long): InstantConsumptionResolution =
        synchronized(stateLock) { resolveInstantConsumptionLocked(nowMs) }

    internal fun displayedInstantConsumption(
        nowMs: Long, gpsSpeedKmh: Double?, gpsAtMs: Long, obdSpeedKmh: Double?
    ): InstantConsumptionResolution {
        val (raw, display) = synchronized(stateLock) {
            val raw = resolveInstantConsumptionLocked(nowMs)
            val speed = resolvedFuelSpeedLocked(nowMs, gpsSpeedKmh, gpsAtMs, obdSpeedKmh)
            raw to InstantConsumptionPolicy.forDisplay(raw, speed)
        }
        logConsumptionResolutionIfNeeded(raw, display, nowMs)
        return display
    }

    private fun resolvedFuelSpeedLocked(
        nowMs: Long, gpsSpeedKmh: Double?, gpsAtMs: Long, obdSpeedKmh: Double?
    ): Double? = resolvedTripSpeedSnapshot(nowMs)?.speedKmh?.toDouble()
        ?: obdSpeedKmh
        ?: gpsSpeedKmh?.takeIf { gpsAtMs > 0 && nowMs - gpsAtMs in 0..2_000L }

    private fun resolveInstantConsumptionLocked(nowMs: Long): InstantConsumptionResolution {
        refreshTelemetrySourceIfStale()
        val source = cachedTelemetrySource
        val can = JancarCanBusClient.state.value
        val gatedCan = if (can.lastFuelSampleAtMs in 1L until minimumSampleAtMs) {
            can.copy(lastFuelSampleAtMs = 0L, instantFuelSample = Float.NaN)
        } else can
        return InstantConsumptionPolicy.resolve(
            nowMs,
            !powerSuspended && (source == SOURCE_AUTO || source == SOURCE_AUTOAI),
            gatedCan
        )
    }

    private fun logConsumptionResolutionIfNeeded(
        raw: InstantConsumptionResolution,
        display: InstantConsumptionResolution,
        nowMs: Long
    ) {
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val filtered = raw.reading != null && display.reading == null
            val signature = "${raw.toDiagnosticLog()} displayFiltered=$filtered"
            val decision = consumptionLogGate.evaluate("${CanBusDiagnosticLogger.activeSessionToken} $signature", nowMs)
            if (decision.shouldLog) CanBusDiagnosticLogger.log(
                "CONSUMPTION_RESOLUTION $signature displayConsumption=${display.reading?.litersPer100Km ?: "--"} " +
                    "consumptionUnit=L/100km suppressed=${decision.suppressed}"
            )
        } else consumptionLogGate.reset()
    }

    // FIX-MODO-BUSQUEDA: activable en campo sin recompilar via:
    // adb shell setprop log.tag.BBird_Sniffer D
    private val MODO_BUSQUEDA: Boolean
        get() = Log.isLoggable("BBird_Sniffer", Log.DEBUG)

    private val EMIT_FRAME_MS       = 40L
    private val SOURCE_TIMEOUT_MS   = 10_000L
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
                reduced, lastCanSpeedEventMs, now
            )
            CarTelemetryStateReducer.resolveTripSpeedSnapshot(
                reduced, lastCanSpeedEventMs, now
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
                        current, lastCanSpeedEventMs, now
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

    private fun procesarCarinfo(intent: Intent) {
        if (telemetrySource != SOURCE_AUTO) return
        val now = elapsedRealtime()
        val extras = IntentCanTelemetryExtras(intent)
        if (!CanBroadcastTelemetryReducer.hasCarInfoSignal(extras)) return
        val speed = CanBroadcastTelemetryReducer.speedSample(extras)
        val rpm = CanBroadcastTelemetryReducer.rpmSample(extras)
        updateState { old ->
            if (now < minimumSampleAtMs || cachedTelemetrySource != SOURCE_AUTO) return@updateState old
            lastCanEventMs = now
            if (speed != null) lastCanSpeedEventMs = now
            if (rpm != null) lastCanRpmEventMs = now
            CarTelemetryStateReducer.resolveDriveValues(
                CanBroadcastTelemetryReducer.reduceCarInfo(old, extras, speed = speed, rpm = rpm)
            )
        }
    }

    private fun procesarHvac(intent: Intent) {
        if (telemetrySource != SOURCE_AUTO) return
        val now = elapsedRealtime()
        val extras = IntentCanTelemetryExtras(intent)
        if (!CanBroadcastTelemetryReducer.hasHvacSignal(extras)) return
        updateState { old ->
            if (now < minimumSampleAtMs || cachedTelemetrySource != SOURCE_AUTO) return@updateState old
            lastCanEventMs = now
            CarTelemetryStateReducer.resolveDriveValues(
                CanBroadcastTelemetryReducer.reduceHvac(old, extras)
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
        val needsReset = synchronized(stateLock) {
            val prevRev = observedPowerRevision
            observedPowerRevision = revision
            !awake || !powerSuspended || prevRev != revision
        }
        if (needsReset) {
            powerSuspended = true
            stopTelemetryWork(cancelScope = false)
            clearTelemetryState()
        }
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
        averageHistory.pause()
        telemetrySourceRevision++
        lastCanEventMs = 0L
        lastCanSpeedEventMs = 0L
        lastCanRpmEventMs = 0L
        pendingState = null
        _state.value = CarTelemetryStateReducer.resolveDriveValues(
            CarTelemetryStateReducer.clearCanTelemetry(_state.value).copy(
                coolantTemp = UNKNOWN_INT,
                batteryVoltage = UNKNOWN_FLOAT
            )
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

    private fun applyTelemetryTimeouts(
        state: CarState,
        nowMs: Long,
        native: JancarCanBusClient.NativeCanState = JancarCanBusClient.state.value,
        icar: JancarCarServiceClient.CarServiceState = JancarCarServiceClient.state.value
    ): CarState {
        val source = cachedTelemetrySource
        val reduced = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = source,
            nowMs = nowMs,
            clocks = TelemetryClocks(
                canEventMs = lastCanEventMs,
                canSpeedEventMs = lastCanSpeedEventMs,
                canRpmEventMs = lastCanRpmEventMs
            ),
            timeoutMs = SOURCE_TIMEOUT_MS,
            fallbacks = FallbackSensors(
                canCoolant = native.coolantTemp,
                canCoolantAtMs = if (native.connected && native.lastCoolantAtMs >= minimumSampleAtMs) native.lastCoolantAtMs else 0L,
                icarBattery = icar.batteryVoltage,
                icarBatteryAtMs = if (icar.connected && icar.lastBatteryAtMs >= minimumSampleAtMs) icar.lastBatteryAtMs else 0L
            )
        )
        val power = JancarMcuEventMonitor.state.value
        val nativeCanEnabled = source == SOURCE_AUTO || source == SOURCE_AUTOAI
        val driverHvacSetpoint = native.driverHvacSetpoint.takeIf {
            nativeCanEnabled && native.connected && power.powerAwake && native.hvacPowerRevision == power.powerRevision
        }
        val range = if (nativeCanEnabled && native.connected &&
            power.powerAwake && native.rangePowerRevision == power.powerRevision &&
            CarTelemetryStateReducer.isFreshSample(native.lastRangeAtMs, nowMs, SOURCE_TIMEOUT_MS)
        ) NativeCanTelemetryReducer.rangeKm(native) else UNKNOWN_INT
        fun freshLight(atMs: Long) = power.powerAwake && atMs >= minimumSampleAtMs &&
            CarTelemetryStateReducer.isFreshSample(atMs, nowMs, SOURCE_TIMEOUT_MS)
        val icarLights = icar.lightMask.takeIf {
            (source == SOURCE_AUTO || source == SOURCE_ICAR) && icar.connected && freshLight(icar.lastLightAtMs)
        } ?: UNKNOWN_INT
        val lightMask = if (nativeCanEnabled && native.connected && freshLight(native.lastLightAtMs)) {
            NativeCanTelemetryReducer.lightMask(native, icarLights)
        } else icarLights
        return reduced.copy(rangeKm = range, lightMask = lightMask, driverHvacSetpoint = driverHvacSetpoint)
    }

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
                !CarTelemetryStateReducer.isFreshSample(nativeState.lastDashboardAtMs, now, SOURCE_TIMEOUT_MS)) {
                return@updateState applyTelemetryTimeouts(old, now, nativeState)
            }
            val speedAccepted = acceptsDriveSample(nativeState.speed, nativeState.lastSpeedAtMs, lastCanSpeedEventMs, now)
            val rpmAccepted = acceptsDriveSample(nativeState.rpm, nativeState.lastRpmAtMs, lastCanRpmEventMs, now)
            val reduction = NativeCanTelemetryReducer.reduce(
                old,
                nativeState,
                acceptSpeed = speedAccepted,
                acceptRpm = rpmAccepted,
                acceptAmbient = nativeState.lastAmbientAtMs >= minimumSampleAtMs &&
                    CarTelemetryStateReducer.isFreshSample(nativeState.lastAmbientAtMs, now, SOURCE_TIMEOUT_MS),
                acceptLights = false
            ) ?: return@updateState applyTelemetryTimeouts(old, now, nativeState)
            nativeCanRecoveryPolicy.observeUsefulData(nativeState.lastDashboardAtMs)
            lastCanEventMs = maxOf(lastCanEventMs, nativeState.lastDashboardAtMs)
            if (speedAccepted) lastCanSpeedEventMs = nativeState.lastSpeedAtMs
            if (rpmAccepted) lastCanRpmEventMs = nativeState.lastRpmAtMs
            applyTelemetryTimeouts(reduction.state, now, nativeState)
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
            val bodyAccepted = carServiceState.lastBodyAtMs >= minimumSampleAtMs &&
                CarTelemetryStateReducer.isFreshSample(carServiceState.lastBodyAtMs, now, SOURCE_TIMEOUT_MS)
            val reduction = IcarTelemetryReducer.reduce(
                old,
                carServiceState,
                acceptSpeed = speedAccepted,
                acceptRpm = rpmAccepted,
                acceptBody = bodyAccepted,
                bodySinceMs = maxOf(1L, minimumSampleAtMs, now - SOURCE_TIMEOUT_MS + 1L)
            ) ?: return@updateState old
            if (reduction.refreshesCanHealth) {
                val healthAtMs = maxOf(
                    if (speedAccepted) carServiceState.lastSpeedAtMs else 0L,
                    if (rpmAccepted) carServiceState.lastRpmAtMs else 0L,
                    if (bodyAccepted) carServiceState.lastBodyAtMs else 0L
                )
                if (healthAtMs > 0L) lastCanEventMs = maxOf(lastCanEventMs, healthAtMs)
            }
            if (speedAccepted) lastCanSpeedEventMs = carServiceState.lastSpeedAtMs
            if (rpmAccepted) lastCanRpmEventMs = carServiceState.lastRpmAtMs
            applyTelemetryTimeouts(reduction.state, now, icar = carServiceState)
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

    private fun allowsAutoAiCan(): Boolean =
        telemetrySource.let { it == SOURCE_AUTO || it == SOURCE_AUTOAI }

    private fun allowsIcar(): Boolean =
        telemetrySource.let { it == SOURCE_AUTO || it == SOURCE_ICAR }

    companion object {
        const val UNKNOWN_INT = Int.MIN_VALUE
        val UNKNOWN_FLOAT: Float = Float.NaN
        const val SOURCE_AUTO = "auto"
        const val SOURCE_AUTOAI = "autoai"
        const val SOURCE_ICAR = "icar"

        internal fun normalizeTelemetrySource(value: String): String = when (value.lowercase()) {
            SOURCE_AUTOAI -> SOURCE_AUTOAI
            SOURCE_ICAR -> SOURCE_ICAR
            else -> SOURCE_AUTO
        }

        const val LIGHT_MASK_LEFT = 1
        const val LIGHT_MASK_RIGHT = 1 shl 1
        const val LIGHT_MASK_HAZARD = 1 shl 2
        private const val NATIVE_CAN_RECOVERY_GRACE_MS = 15_000L
        private const val NATIVE_CAN_RECOVERY_INTERVAL_MS = 30_000L
        private const val NATIVE_CAN_RECOVERY_MAX_ATTEMPTS = 3
    }

    private class IntentCanTelemetryExtras(private val intent: Intent) : CanTelemetryExtras {
        override fun contains(key: String): Boolean = intent.hasExtra(key)

        @Suppress("DEPRECATION")
        override fun value(key: String): Any? = runCatching { intent.extras?.get(key) }.getOrNull()
    }
}

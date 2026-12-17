package com.ruben.launcherruby.hardware.canbus.client

import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.*
import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig
import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfigReader
import com.ruben.launcherruby.hardware.canbus.connection.JancarCanBusConnectionController
import com.ruben.launcherruby.hardware.jancar.connection.transactParcel
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Cliente de diagnóstico pasivo para el servicio CAN Jancar.
 *
 * Usa transacciones Binder de solo lectura verificadas en la APK original.
 * No contiene ninguna llamada de escritura hacia el vehículo.
 */
object JancarCanBusClient {

    data class CallbackDiagnostics(
        val counts: Map<String, Int> = emptyMap(),
        val outcomes: Map<String, CallbackOutcome> = emptyMap()
    ) {
        fun toDiagnosticLines(): List<String> =
            if (counts.isEmpty()) {
                listOf("none=0")
            } else {
                counts.toSortedMap().map { (name, count) -> "$name=$count" }
            }

        fun outcomeLines(): List<String> = outcomes.toSortedMap().map { (name, outcome) ->
            "CALLBACK_OUTCOME family=$name received=${counts[name] ?: 0} " +
                "decoded=${outcome.decoded} null=${outcome.nulls} invalid=${outcome.invalid}"
        }
    }

    data class CallbackOutcome(val decoded: Int, val nulls: Int, val invalid: Int)

    data class NativeCanState(
        val connected: Boolean = false,
        val rpm: Int = UNKNOWN_INT,
        val speed: Int = UNKNOWN_INT,
        val rangeKm: Int = UNKNOWN_INT,
        val coolantTemp: Int = UNKNOWN_INT,
        val ambientTemp: Int = UNKNOWN_INT,
        val leftTurn: Int = UNKNOWN_INT,
        val rightTurn: Int = UNKNOWN_INT,
        val hazard: Int = UNKNOWN_INT,
        val cabin: CabinSnapshot = CabinSnapshot(),
        val lastDashboardAtMs: Long = 0L,
        // OEM decoded sample; clock measures Dashboard delivery, not ECU signal generation.
        val instantFuelSample: Float = Float.NaN,
        val fuelUnit: String = "unknown",
        val lastFuelSampleAtMs: Long = 0L,
        // Observed value continuity only; an unchanged value can be a genuine new sample.
        val fuelValueChangedAtMs: Long = 0L,
        val repeatedFuelCallbacks: Int = 0,
        val lastRangeAtMs: Long = 0L,
        val rangePowerRevision: Long? = null,
        val lastSpeedAtMs: Long = 0L,
        val lastRpmAtMs: Long = 0L,
        val lastCoolantAtMs: Long = 0L,
        val lastAmbientAtMs: Long = 0L,
        val lastLightAtMs: Long = 0L,
        val lastCabinAtMs: Long = 0L,
        val lastEvent: String = "idle",
        val driverHvacSetpoint: HvacSetpoint? = null,
        val hvacPowerRevision: Long? = null
    )

    data class CabinSnapshot(
        val bonnet: Int = UNKNOWN_INT,
        val frontLeftDoor: Int = UNKNOWN_INT,
        val frontRightDoor: Int = UNKNOWN_INT,
        val rearLeftDoor: Int = UNKNOWN_INT,
        val rearRightDoor: Int = UNKNOWN_INT,
        val trunk: Int = UNKNOWN_INT,
        val electricTrunk: Int = UNKNOWN_INT,
        val electricTrunkDirection: Int = UNKNOWN_INT,
        val leftSafetyBelt: Int = UNKNOWN_INT,
        val rightSafetyBelt: Int = UNKNOWN_INT,
        val sunroof: Int = UNKNOWN_INT,
        val sunroofSunshade: Int = UNKNOWN_INT,
        val frontLeftWindow: Int = UNKNOWN_INT,
        val frontRightWindow: Int = UNKNOWN_INT,
        val rearLeftWindow: Int = UNKNOWN_INT,
        val rearRightWindow: Int = UNKNOWN_INT,
        val lockStatus: Int = UNKNOWN_INT,
        val seatUpDownMove: Int = UNKNOWN_INT,
        val seatFrontRearMove: Int = UNKNOWN_INT,
        val seatHighLowMove: Int = UNKNOWN_INT,
        val seatBackUpDownMove: Int = UNKNOWN_INT,
        val seatBackFrontRearMove: Int = UNKNOWN_INT
    ) {
        // (nombre, bit de máscara, valor) de cada apertura conocida. Fuente única para
        // hasKnownOpening/simpleDoorMask/openParts → evita repetir 8 ifs en cada método
        // (reduce la complejidad cognitiva que marcaba SonarQube S3776).
        private fun aperturas(): List<Triple<String, Int, Int>> = listOf(
            Triple("frontLeftDoor", DOOR_FRONT_LEFT, frontLeftDoor),
            Triple("frontRightDoor", DOOR_FRONT_RIGHT, frontRightDoor),
            Triple("rearLeftDoor", DOOR_REAR_LEFT, rearLeftDoor),
            Triple("rearRightDoor", DOOR_REAR_RIGHT, rearRightDoor),
            Triple("trunk", DOOR_TRUNK, trunk),
            Triple("bonnet", DOOR_BONNET, bonnet),
            Triple("sunroof", DOOR_SUNROOF, sunroof),
            Triple("electricTrunk", DOOR_ELECTRIC_TRUNK, electricTrunk)
        )

        fun hasKnownOpening(): Boolean = aperturas().any { it.third != UNKNOWN_INT }

        fun simpleDoorMask(): Int {
            if (!hasKnownOpening()) return UNKNOWN_INT
            return aperturas().filter { it.third == STATUS_OPEN }
                .fold(0) { mask, apertura -> mask or apertura.second }
        }

        fun openParts(): String {
            if (!hasKnownOpening()) return "--"
            return aperturas().filter { it.third == STATUS_OPEN }
                .joinToString("+") { it.first }
                .ifBlank { "none" }
        }



    }

    // Scope process-scoped, diseñado para vivir con la aplicación y manejar reconexiones.
    // Solo lanza coroutines de corta duración (captureSnapshot), por lo que no hay riesgo de leak.
    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.canBusIpc)
    private val _state = MutableStateFlow(NativeCanState())
    val state: StateFlow<NativeCanState> = _state.asStateFlow()
    private val callbackCounts = ConcurrentHashMap<String, CanCallbackCounter>()
    private val dashboardLogGate = ChangedOrHeartbeatGate(DASHBOARD_HEARTBEAT_MS)
    private val fuelSampleLogGate = FuelSampleDiagnosticGate()
    private val steerLogGate = ChangedOrHeartbeatGate(DEFAULT_CALLBACK_HEARTBEAT_MS)
    private val radarLogGate = ChangedOrHeartbeatGate(DEFAULT_CALLBACK_HEARTBEAT_MS)
    private val hvacLogGate = ChangedOrHeartbeatGate(DEFAULT_CALLBACK_HEARTBEAT_MS)
    private val unsupportedLogGates = ConcurrentHashMap<String, ChangedOrHeartbeatGate>()
    private val dashboardDiagnostics = AtomicReference(DashboardDiagnosticData())
    private val alarmResourceCache = ConcurrentHashMap<Int, String>()
    @Volatile
    private var cachedCanResources: android.content.res.Resources? = null
    private val lastAlarmDiagnostic = AtomicReference<String?>(null)
    @Volatile
    private var hvacSetpointCalibration = PsaHvacSetpointCalibration.from(JancarCanBoxConfig())
    private var appContext: Context? = null
    private var listenerGeneration = Long.MIN_VALUE
    private var canListener: IBinder? = null
    private val callbackSequences = java.util.concurrent.ConcurrentHashMap<Int, Long>(6)

    private fun createListener(generation: Long) = object : Binder() {
        init {
            attachInterface(null, CAN_LISTENER_DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(CAN_LISTENER_DESCRIPTOR)
                return true
            }

            return runCatching {
                var handled = true
                var writeReply = true
                if (code == CALLBACK_ALARM) {
                    val active = connectionController.activeConnection()
                    if (active != null && active.second == generation) {
                        data.enforceInterface(CAN_LISTENER_DESCRIPTOR)
                        val counter = countCallback("ALARM")
                        if (CanBusDiagnosticLogger.isAcceptingEvents) readAlarmList(data, counter)
                    }
                } else {
                    connectionController.runIfCurrent(generation) {
                        data.enforceInterface(CAN_LISTENER_DESCRIPTOR)
                        when (code) {
                            CALLBACK_HVAC -> logParcelable("HVAC", data, ::readHvac)
                            CALLBACK_CABIN -> recordCallback("CABIN", code, data, ::readCabin)
                            CALLBACK_RADAR -> recordCallback("RADAR", code, data, ::readRadar)
                            CALLBACK_STEER -> recordCallback("STEER", code, data, ::readSteer)
                            CALLBACK_LIGHT -> recordCallback("LIGHT", code, data, ::readLight)
                            CALLBACK_DASHBOARD -> recordCallback("DASHBOARD", code, data) {
                                readDashboard(it, isCallback = true)
                            }
                            CALLBACK_TPMS -> logUnsupportedCallback("TPMS", data)
                            CALLBACK_DTC -> logUnsupportedCallback("DTC", data)
                            CALLBACK_BACK_VIEW -> logUnsupportedCallback("BACK_VIEW", data)
                            CALLBACK_RIGHT_VIEW -> logUnsupportedCallback("RIGHT_VIEW", data)
                            CALLBACK_PANORAMIC -> logUnsupportedCallback("PANORAMIC", data)
                            CALLBACK_PARKING_ASSIST -> logUnsupportedCallback("PARKING_ASSIST", data)
                            CALLBACK_AUDIO -> logUnsupportedCallback("AUDIO", data)
                            CALLBACK_PROPERTY_LIST -> logUnsupportedCallback("PROPERTY_LIST", data)
                            CALLBACK_DIAGNOSE -> logUnsupportedCallback("DIAGNOSE", data)
                            CALLBACK_CAR_PROPERTIES -> logUnsupportedCallback("CAR_PROPERTIES", data)
                            else -> {
                                writeReply = false
                                handled = super.onTransact(code, data, reply, flags)
                            }
                        }
                    }
                }
                if (writeReply) reply?.writeNoException()
                handled
            }.getOrElse { error ->
                CanBusDiagnosticLogger.log("CALLBACK_ERROR code=$code error=${error.javaClass.simpleName}:${error.message}")
                reply?.writeNoException()
                true
            }
        }
    }

    private val connectionController = JancarCanBusConnectionController(
        scope = scope,
        resolveCanBusBinder = ::getCanService,
        onBinderReady = ::onBinderReady,
        onConnectionChanged = ::publishConnection,
        onDiagnostic = CanBusDiagnosticLogger::log,
        wakeContext = DispatcherProvider.io,
        onBinderResumed = ::readInitialState
    )

    private fun onBinderReady(binder: IBinder, generation: Long) {
        val config = JancarCanBoxConfigReader.read(requireNotNull(appContext))
        val unit = com.ruben.launcherruby.hardware.canbus.state.InstantConsumptionPolicy.unitFor(config)
        connectionController.runIfCurrent(generation) {
            hvacSetpointCalibration = PsaHvacSetpointCalibration.from(config)
            _state.update { it.copy(fuelUnit = unit) }
        }
        CanBusDiagnosticLogger.log("FUEL_CONTRACT ${fuelContractLog(unit)}")
        registerListener(binder, generation)
        readInitialState(binder, generation)
    }

    fun start(context: Context) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        connectionController.start(applicationContext)
    }

    internal fun setPowerAwake(context: Context, awake: Boolean) = connectionController.setPowerAwake(context, awake)

    fun captureSnapshot() {
        scope.launch {
            val connection = connectionController.activeConnection()
            if (connection == null) {
                CanBusDiagnosticLogger.log("SNAPSHOT_SKIPPED reason=not_connected")
                return@launch
            }
            CanBusDiagnosticLogger.log("SNAPSHOT_REQUEST")
            readInitialState(connection.first, connection.second)
        }
    }

    internal fun resetDiagnosticLogGates() {
        callbackCounts.clear()
        dashboardLogGate.reset()
        fuelSampleLogGate.reset()
        steerLogGate.reset()
        radarLogGate.reset()
        hvacLogGate.reset()
        lastAlarmDiagnostic.set(null)
        unsupportedLogGates.clear()
    }

    fun requestPassiveRecovery(reason: String, attempt: Int) {
        scope.launch {
            val connection = connectionController.activeConnection()
            if (connection == null) {
                CanBusDiagnosticLogger.log(
                    "CAN_HEALTH_RECOVERY_SKIPPED attempt=$attempt reason=$reason state=not_connected"
                )
                return@launch
            }
            CanBusDiagnosticLogger.log(
                "CAN_HEALTH_RECOVERY attempt=$attempt reason=$reason action=reregister_and_snapshot"
            )
            runCatching {
                registerListener(connection.first, connection.second)
                readInitialState(connection.first, connection.second)
            }.onFailure { error ->
                CanBusDiagnosticLogger.log(
                    "CAN_HEALTH_RECOVERY_ERROR attempt=$attempt " +
                        "error=${error.javaClass.simpleName}:${error.message}"
                )
            }
        }
    }

    fun callbackDiagnostics(): CallbackDiagnostics {
        val snapshots = callbackCounts.mapValues { (_, counter) -> counter.snapshot() }
        return CallbackDiagnostics(
            snapshots.mapValues { it.value.received },
            snapshots.mapValues { (_, count) -> CallbackOutcome(count.decoded, count.nulls, count.invalid) }
        )
    }

    private fun getCanService(uiBinder: IBinder): IBinder? {
        var failure: Throwable? = null
        val resolved = uiBinder.transactParcel(
            descriptor = CAN_UI_DESCRIPTOR,
            code = TRANSACTION_GET_CAN_SERVICE,
            onError = { failure = it },
            write = { data -> data.writeString("CanBusManager") },
            read = { reply -> reply.readStrongBinder() }
        )
        failure?.let { throw it }
        return resolved
    }

    private fun registerListener(binder: IBinder, generation: Long) {
        var listener: IBinder? = null
        check(connectionController.runIfCurrent(generation) {
            if (listenerGeneration != generation) {
                canListener = createListener(generation)
                listenerGeneration = generation
            }
            listener = canListener
        }) { "CAN listener setup suspended or superseded" }
        var failure: Throwable? = null
        val accepted = binder.transactParcel(
            descriptor = CAN_BUS_DESCRIPTOR,
            code = TRANSACTION_REGISTER_LISTENER,
            onDeadObject = { connectionController.onDeadBinder(binder, generation) },
            onError = { failure = it },
            write = { data -> data.writeStrongBinder(listener) },
            read = { true }
        ) == true
        failure?.let { throw it }
        check(accepted) { "CAN listener registration rejected" }
        CanBusDiagnosticLogger.log("LISTENER_REGISTERED")
    }

    private fun readInitialState(
        binder: IBinder,
        generation: Long,
        powerRevision: Long = connectionController.powerRevision
    ) {
        if (!readGuardedGetter(binder, generation, powerRevision, "CABIN", TRANSACTION_GET_CABIN, CALLBACK_CABIN, ::readCabin)) return
        if (!readGuardedGetter(binder, generation, powerRevision, "RADAR", TRANSACTION_GET_RADAR, CALLBACK_RADAR, ::readRadar)) return
        if (!readGuardedGetter(binder, generation, powerRevision, "STEER", TRANSACTION_GET_STEER, CALLBACK_STEER, ::readSteer)) return
        if (!readGuardedGetter(binder, generation, powerRevision, "LIGHT", TRANSACTION_GET_LIGHT, CALLBACK_LIGHT, ::readLight)) return
        readGuardedGetter(binder, generation, powerRevision, "DASHBOARD", TRANSACTION_GET_DASHBOARD, CALLBACK_DASHBOARD) {
            readDashboard(it, isCallback = false)
        }
    }

    private fun recordCallback(name: String, code: Int, data: Parcel, reader: (Parcel) -> Unit) =
        logParcelable(name, data) { parcel ->
            reader(parcel)
            callbackSequences.compute(code) { _, current -> (current ?: 0L) + 1L }
        }

    private fun readGuardedGetter(
        binder: IBinder,
        generation: Long,
        powerRevision: Long,
        name: String,
        code: Int,
        callbackCode: Int,
        reader: (Parcel) -> Unit
    ): Boolean {
        var sequence = 0L
        if (!connectionController.runIfCurrent(generation) { sequence = callbackSequences[callbackCode] ?: 0L }) return false
        return readGetter(binder, generation, powerRevision, name, code) { parcel ->
            if ((callbackSequences[callbackCode] ?: 0L) == sequence) reader(parcel)
        }
    }

    private fun readGetter(
        binder: IBinder,
        generation: Long,
        powerRevision: Long,
        name: String,
        code: Int,
        reader: (Parcel) -> Unit
    ): Boolean {
        if (!connectionController.runIfCurrent(generation) {} ||
            connectionController.powerRevision != powerRevision) return false
        var dead = false
        var failure: Throwable? = null
        val supported = binder.transactParcel(
            descriptor = CAN_BUS_DESCRIPTOR,
            code = code,
            onDeadObject = {
                dead = true
                connectionController.onDeadBinder(binder, generation)
            },
            onError = { failure = it },
            read = { reply ->
                val present = reply.readRequiredInt()
                if (present != 0) {
                    connectionController.runIfCurrent(generation) {
                        if (connectionController.powerRevision == powerRevision) reader(reply)
                    }
                } else if (CanBusDiagnosticLogger.isAcceptingEvents) {
                    CanBusDiagnosticLogger.log("INITIAL_$name null")
                }
                true
            }
        )
        failure?.let { error ->
            CanBusDiagnosticLogger.log("INITIAL_${name}_ERROR ${error.javaClass.simpleName}:${error.message}")
            return !dead
        }
        if (supported == null) {
            CanBusDiagnosticLogger.log("INITIAL_${name}_UNSUPPORTED")
        }
        return !dead
    }

    private fun logParcelable(name: String, data: Parcel, reader: (Parcel) -> Unit) {
        val counter = countCallback(name)
        try {
            val present = data.readRequiredInt()
            if (present != 0) {
                reader(data)
                counter.decoded()
            } else {
                counter.absent()
                CanBusDiagnosticLogger.log("CALLBACK_$name null")
            }
        } catch (error: Exception) {
            counter.invalid()
            throw error
        }
    }

    private fun logUnsupportedCallback(name: String, data: Parcel) {
        countCallback(name)
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val preview = parcelHexPreview(data)
        val decision = unsupportedLogGates.getOrPut(name) {
            ChangedOrHeartbeatGate(RAW_CALLBACK_HEARTBEAT_MS)
        }.evaluate(preview, SystemClock.elapsedRealtime(), rawCanLoggingEnabled())
        if (!decision.shouldLog) return
        CanBusDiagnosticLogger.log(
            "CALLBACK_$name received bytes=${data.dataAvail()} hex=$preview " +
                "suppressed=${decision.suppressed}"
        )
    }

    private fun countCallback(name: String): CanCallbackCounter =
        callbackCounts.getOrPut(name) { CanCallbackCounter() }.also { it.receive() }

    private fun parcelHexPreview(parcel: Parcel): String {
        val bytes = runCatching { parcel.marshall() }.getOrNull() ?: return "unavailable"
        val start = parcel.dataPosition().coerceIn(0, bytes.size)
        val end = minOf(bytes.size, start + HEX_PREVIEW_BYTES)
        if (start >= end) return "empty"

        val builder = StringBuilder((end - start) * HEX_CHARS_PER_BYTE)
        for (i in start until end) {
            if (i > start) builder.append(' ')
            val value = bytes[i].toInt() and BYTE_MASK
            builder.append(HEX_CHARS[value ushr HEX_SHIFT])
            builder.append(HEX_CHARS[value and HEX_MASK])
        }
        return builder.toString()
    }

    private fun readDashboard(parcel: Parcel, isCallback: Boolean) {
        require(parcel.dataAvail() >= DASHBOARD_MIN_PARCEL_BYTES) {
            "truncated DashboardInfo: ${parcel.dataAvail()} bytes, expected at least 72"
        }
        parcel.readInt() // Gear is not a validated manual-gear signal on this profile.
        val odo = parcel.readInt()
        val range = parcel.readInt()
        val rpm = parcel.readInt()
        val speed = parcel.readInt()
        parcel.readInt() // runningTime: unavailable for this PSA profile
        parcel.readInt() // fuelTankage: unavailable for this PSA profile

        parcel.readFloat() // fuel: unavailable for this PSA profile
        parcel.readFloat() // fuel percentage: unavailable for this PSA profile
        parcel.readFloat() // Average consumption is not used by the launcher.
        val instFuel = parcel.readFloat()
        val coolant = parcel.readFloat()
        parcel.readFloat() // oil temperature: unavailable for this PSA profile
        parcel.readFloat() // inlet temperature: unavailable for this PSA profile
        val ambient = parcel.readFloat()

        parcel.readInt() // accelerator pedal: unavailable for this PSA profile
        parcel.readInt() // brake pedal: unavailable for this PSA profile
        parcel.readInt() // throttle: unavailable for this PSA profile

        val now = SystemClock.elapsedRealtime()
        val power = JancarMcuEventMonitor.state.value
        val validRange = power.powerAwake && range in 0..MAX_RANGE_KM
        val coolantTelemetry = coolant.toTelemetryInt()
        val ambientTelemetry = ambient.toExteriorTemperatureInt()
        val observed = _state.updateAndGet {
            val repeatedFuel = isCallback && it.lastFuelSampleAtMs > 0L &&
                (instFuel == it.instantFuelSample || (instFuel.isNaN() && it.instantFuelSample.isNaN()))
            it.copy(
                connected = true,
                rangeKm = if (validRange) range else it.rangeKm,
                lastRangeAtMs = if (validRange) now else it.lastRangeAtMs,
                rangePowerRevision = if (validRange) power.powerRevision else it.rangePowerRevision,
                // Getters return cached OEM DashboardInfo and must never stamp live drive freshness.
                rpm = if (isCallback) rpm.validNonNegativeOr(it.rpm) else it.rpm,
                speed = if (isCallback) speed.validNonNegativeOr(it.speed) else it.speed,
                lastSpeedAtMs = if (isCallback && speed >= 0) now else it.lastSpeedAtMs,
                lastRpmAtMs = if (isCallback && rpm >= 0) now else it.lastRpmAtMs,
                lastCoolantAtMs = if (coolantTelemetry != UNKNOWN_INT) now else it.lastCoolantAtMs,
                coolantTemp = coolantTelemetry.knownOr(it.coolantTemp),
                ambientTemp = ambientTelemetry.knownOr(it.ambientTemp),
                lastAmbientAtMs = if (ambientTelemetry != UNKNOWN_INT) now else it.lastAmbientAtMs,
                lastDashboardAtMs = if (isCallback) now else it.lastDashboardAtMs,
                instantFuelSample = if (isCallback) instFuel else it.instantFuelSample,
                lastFuelSampleAtMs = if (isCallback) now else it.lastFuelSampleAtMs,
                fuelValueChangedAtMs = if (isCallback && !repeatedFuel) now else it.fuelValueChangedAtMs,
                repeatedFuelCallbacks = if (!isCallback) it.repeatedFuelCallbacks else if (repeatedFuel)
                    (it.repeatedFuelCallbacks.toLong() + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0,
                lastEvent = if (isCallback) "dashboard" else it.lastEvent
            )
        }

        val merged = dashboardDiagnostics.updateAndGet { current ->
            current.merge(
                tripOneKm = if (odo >= 0) odo else UNKNOWN_INT,
                rangeKm = if (range >= 0) range else UNKNOWN_INT,
                ambientStored = ambient
            )
        }
        if (isCallback) {
            CanBusDiagnosticLogger.recordDashboardCallback(now)
        }
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val rawCanDebug = rawCanLoggingEnabled()
            val tripLog = merged.toTripLog()
            val decision = dashboardLogGate.evaluate(tripLog, now, rawCanDebug)
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "PSA_TRIP $tripLog " +
                        "sampleElapsedMs=$now suppressed=${decision.suppressed} " +
                        "source=${if (isCallback) "dashboard_callback" else "dashboard_getter"} " +
                        "logMode=${if (rawCanDebug) "raw_debug" else "state_change_or_10s_heartbeat"}"
                )
            }

            // Fuel samples use their own bounded cadence. Enabling raw callback diagnostics
            // keeps PSA_TRIP verbose, but never bypasses this 1 Hz sample limit.
            // Speed is from this DashboardInfo, so a retained fused value cannot hide a missing signal.
            if (isCallback) {
                val sampleDecision = fuelSampleLogGate.evaluate(now)
                if (sampleDecision.shouldLog) {
                    CanBusDiagnosticLogger.log(
                        "PSA_TRIP_SAMPLE source=dashboard_callback sampling=1hz rawCanDebug=$rawCanDebug " +
                            "sampleElapsedMs=$now sampleGapMs=${sampleDecision.sampleGapMs} " +
                            "callbacksSuppressed=${sampleDecision.callbacksSuppressed} " +
                            "speedKmh=${speed.asDiagnosticLogValue()} " +
                            "instFuelSample=$instFuel " +
                            com.ruben.launcherruby.hardware.canbus.diagnostics.fuelContinuityLog(observed, now)
                    )
                }
            }
        }
    }

    private fun readCabin(parcel: Parcel) {
        val cabin = readCabinSnapshot(parcel)
        _state.update { it.copy(
            connected = true,
            cabin = cabin,
            lastCabinAtMs = SystemClock.elapsedRealtime(),
            lastEvent = "cabin"
        ) }
    }

    private fun readCabinSnapshot(parcel: Parcel): CabinSnapshot =
        // Orden verificado en CabinInfo.writeToParcel() de la APK OEM.
        // Algunas builds descompiladas muestran CREATORs inconsistentes; leer
        // de forma tolerante evita descartar el evento entero si faltan campos finales.
        CabinSnapshot(
            bonnet = parcel.readOptionalInt(),
            frontLeftDoor = parcel.readOptionalInt(),
            frontRightDoor = parcel.readOptionalInt(),
            rearLeftDoor = parcel.readOptionalInt(),
            rearRightDoor = parcel.readOptionalInt(),
            trunk = parcel.readOptionalInt(),
            electricTrunk = parcel.readOptionalInt(),
            electricTrunkDirection = parcel.readOptionalInt(),
            leftSafetyBelt = parcel.readOptionalInt(),
            rightSafetyBelt = parcel.readOptionalInt(),
            sunroof = parcel.readOptionalInt(),
            sunroofSunshade = parcel.readOptionalInt(),
            frontLeftWindow = parcel.readOptionalInt(),
            frontRightWindow = parcel.readOptionalInt(),
            rearLeftWindow = parcel.readOptionalInt(),
            rearRightWindow = parcel.readOptionalInt(),
            lockStatus = parcel.readOptionalInt(),
            seatUpDownMove = parcel.readOptionalInt(),
            seatFrontRearMove = parcel.readOptionalInt(),
            seatHighLowMove = parcel.readOptionalInt(),
            seatBackUpDownMove = parcel.readOptionalInt(),
            seatBackFrontRearMove = parcel.readOptionalInt()
        )

    private fun publishConnection(connected: Boolean, event: String) {
        if (!connected && event == "power_suspended") {
            dashboardDiagnostics.set(DashboardDiagnosticData())
        }
        _state.update {
            if (!connected) NativeCanState(fuelUnit = it.fuelUnit, lastEvent = event)
            else it.copy(connected = true, lastEvent = event)
        }
    }

    private fun Float.toTelemetryInt(): Int =
        if (isFinite() && this > INVALID_TEMPERATURE_THRESHOLD) toInt() else UNKNOWN_INT

    // El canbox AutoAI transmite ambient = (°C real + 40), con °C real clamp ∈ [-85,175]
    // ⇒ valor almacenado ∈ [-45,215]. Ref OEM: DashBoardInfo.setAmbientTemp() { ambientTemp = f + 40 }.
    // Decodificar restando el offset y luego validar una banda exterior realista (no descartar el crudo).
    private fun Float.toExteriorTemperatureInt(): Int {
        val stored = toTelemetryInt()
        if (stored !in AMBIENT_STORED_MIN..AMBIENT_STORED_MAX) return UNKNOWN_INT
        val celsius = stored - AMBIENT_TEMP_OFFSET_C
        return celsius.takeIf { it in EXTERIOR_TEMP_MIN_C..EXTERIOR_TEMP_MAX_C } ?: UNKNOWN_INT
    }

    private fun readSteer(parcel: Parcel) {
        val eps = parcel.readRequiredInt()
        parcel.readRequiredInt() // omega is not populated by RePsaProtocol
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val diagnostic = "angleDeg=${quantizeSteeringAngle(eps).asDiagnosticLogValue()}"
            val decision = steerLogGate.evaluate(
                diagnostic,
                SystemClock.elapsedRealtime(),
                rawCanLoggingEnabled()
            )
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "PSA_STEERING $diagnostic suppressed=${decision.suppressed}"
                )
            }
        }
    }

    private fun readLight(parcel: Parcel) {
        val left = parcel.readRequiredInt()
        val right = parcel.readRequiredInt()
        val emergency = parcel.readRequiredInt()
        publishLight(left, right, emergency)
    }

    private fun publishLight(left: Int, right: Int, emergency: Int) {
        _state.update { it.copy(
            connected = true,
            leftTurn = left,
            rightTurn = right,
            hazard = emergency,
            lastLightAtMs = SystemClock.elapsedRealtime(),
            lastEvent = "light"
        ) }
    }

    private fun readRadar(parcel: Parcel) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        require(parcel.dataAvail() >= 28 * Int.SIZE_BYTES + Float.SIZE_BYTES) {
            "truncated RadarInfo: ${parcel.dataAvail()} bytes"
        }

        val values = IntArray(28) { parcel.readInt() }
        val distanceValue = parcel.readFloat()
        val logStr = "frontOn=${values[0].asDiagnosticLogValue()} " +
            "rearOn=${values[1].asDiagnosticLogValue()} " +
            "sideOn=${values[2].asDiagnosticLogValue()} unit=${values[3].asDiagnosticLogValue()} " +
            "front=${values.asRadarArray(8)} rear=${values.asRadarArray(12)} " +
            "left=${values.asRadarArray(16)} right=${values.asRadarArray(20)} " +
            "show=${values[24].asDiagnosticLogValue()} " +
            "volume=${values[27].asDiagnosticLogValue()} " +
            "distance=${distanceValue.asDiagnosticLogValue()}"
        val decision = radarLogGate.evaluate(
            logStr,
            SystemClock.elapsedRealtime(),
            rawCanLoggingEnabled()
        )
        if (decision.shouldLog) {
            CanBusDiagnosticLogger.log(
                "PSA_PARKING $logStr suppressed=${decision.suppressed}"
            )
        }
    }

    private fun readHvac(parcel: Parcel) {
        val leading = IntArray(HVAC_LEADING_INT_COUNT) { parcel.readRequiredInt() }
        val temperatures = FloatArray(HVAC_FLOAT_COUNT) { parcel.readRequiredFloat() }
        val airflow = IntArray(HVAC_AIRFLOW_INT_COUNT) { parcel.readRequiredInt() }

        val oemLeftTemp = temperatures[HVAC_LEFT_TEMP]
        val oemRightTemp = temperatures[HVAC_RIGHT_TEMP]
        val leftUnit = leading[HVAC_LEFT_UNIT]
        val rightUnit = leading[HVAC_RIGHT_UNIT].takeUnless { it == UNKNOWN_INT } ?: leftUnit
        val leftMin = temperatures[HVAC_LEFT_MIN]
        val leftMax = temperatures[HVAC_LEFT_MAX]
        val leftSetpoint = hvacSetpointCalibration.resolve(oemLeftTemp, leftUnit, leftMin, leftMax)
        val power = JancarMcuEventMonitor.state.value
        if (power.powerAwake) {
            val setpoint = leftSetpoint.takeIf { it.limit != null || it.celsius in 10f..40f }
            _state.update { state ->
                if (state.driverHvacSetpoint == setpoint && state.hvacPowerRevision == power.powerRevision) state
                else state.copy(driverHvacSetpoint = setpoint, hvacPowerRevision = power.powerRevision)
            }
        }
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return

        // PSA leaves right-side metadata unset and the OEM uses the shared front range.
        val rightMin = temperatures[HVAC_RIGHT_MIN].takeUnless {
            it == UNKNOWN_INT.toFloat() && rightUnit == leftUnit
        } ?: leftMin
        val rightMax = temperatures[HVAC_RIGHT_MAX].takeUnless {
            it == UNKNOWN_INT.toFloat() && rightUnit == leftUnit
        } ?: leftMax

        val diagnostic = HvacDiagnosticData(
            power = leading[HVAC_POWER],
            ac = leading[HVAC_AC],
            maxAc = leading[HVAC_MAX_AC],
            recirculation = leading[HVAC_RECIRCULATION],
            autoRecirculation = leading[HVAC_AUTO_RECIRCULATION],
            dual = leading[HVAC_DUAL],
            frontDemist = leading[HVAC_FRONT_DEMIST],
            rearDemist = leading[HVAC_REAR_DEMIST],
            leftTemp = leftSetpoint,
            rightTemp = hvacSetpointCalibration.resolve(oemRightTemp, rightUnit, rightMin, rightMax),
            oemLeftTemp = oemLeftTemp,
            oemRightTemp = oemRightTemp,
            leftUnit = leftUnit,
            rightUnit = rightUnit,
            leftMin = leftMin,
            leftMax = leftMax,
            rightMin = rightMin,
            rightMax = rightMax,
            fanLevel = airflow[HVAC_FRONT_FAN],
            airflowMode = airflow[HVAC_FRONT_AIRFLOW_MODE],
            outsideTemp = temperatures[HVAC_OUTSIDE_TEMP]
        ).toLog()
        val decision = hvacLogGate.evaluate(
            diagnostic,
            SystemClock.elapsedRealtime(),
            rawCanLoggingEnabled()
        )
        if (decision.shouldLog) {
            CanBusDiagnosticLogger.log("PSA_HVAC $diagnostic suppressed=${decision.suppressed}")
        }
    }

    private fun readAlarmList(parcel: Parcel, counter: CanCallbackCounter) {
        runCatching {
            val groupCount = parcel.readRequiredInt()
            require(isValidAlarmGroupCount(groupCount)) { "invalid group count=$groupCount" }
            val groups = buildList(groupCount) {
                repeat(groupCount) {
                    val present = parcel.readRequiredInt()
                    if (present != 0) add(parcel.readAlarmGroup())
                }
            }
            val diagnostic = groups.toAlertLog().orEmpty()
            counter.decoded()
            if (lastAlarmDiagnostic.getAndSet(diagnostic) == diagnostic) return
            val event = if (diagnostic.isBlank()) "state=clear" else diagnostic
            CanBusDiagnosticLogger.log("PSA_ALERTS $event")
        }.onFailure { error ->
            counter.invalid()
            logDecodeError("ALARM", error)
        }
    }

    private fun Parcel.readAlarmGroup(): AlarmDiagnosticGroup {
        val groupId = readRequiredInt()
        val entryCount = readRequiredInt()
        require(isValidAlarmEntryCount(entryCount)) {
            "invalid entry count=$entryCount group=$groupId"
        }
        val entries = buildList(entryCount) {
            repeat(entryCount) {
                readRequiredString() // Parcelable class name
                val fontType = readRequiredInt()
                val resourceId = readRequiredInt()
                val literal = readNullableString()
                val text = literal?.takeIf { it.isNotBlank() }
                    ?: resolveAlarmResource(resourceId)
                add(AlarmDiagnosticEntry(title = fontType == ALARM_FONT_TITLE, text = text))
            }
        }
        return AlarmDiagnosticGroup(groupId = groupId, entries = entries)
    }

    private fun resolveAlarmResource(resourceId: Int): String {
        if (resourceId == 0) return "--"
        alarmResourceCache[resourceId]?.let { return it }
        val resolved = runCatching {
            val resources = cachedCanResources ?: run {
                val context = requireNotNull(appContext) { "application context unavailable" }
                context.packageManager.getResourcesForApplication(CAN_PACKAGE).also {
                    cachedCanResources = it
                }
            }
            resources.getString(resourceId).replace('\n', ' ').replace('\r', ' ')
        }.getOrNull()
        if (resolved != null) {
            if (alarmResourceCache.size < MAX_ALARM_RESOURCE_CACHE) {
                alarmResourceCache.putIfAbsent(resourceId, resolved)
            }
            return resolved
        }
        return "0x${resourceId.toUInt().toString(16)}"
    }

    private fun logDecodeError(source: String, error: Throwable) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val diagnostic = "${error.javaClass.simpleName}:${error.message}"
        val decision = unsupportedLogGates.getOrPut("${source}_DECODE_ERROR") {
            ChangedOrHeartbeatGate(RAW_CALLBACK_HEARTBEAT_MS)
        }.evaluate(diagnostic, SystemClock.elapsedRealtime(), rawCanLoggingEnabled())
        if (decision.shouldLog) {
            CanBusDiagnosticLogger.log(
                "PSA_${source}_DECODE_ERROR $diagnostic suppressed=${decision.suppressed}"
            )
        }
    }

    private fun rawCanLoggingEnabled(): Boolean =
        android.util.Log.isLoggable("BBird_CanRaw", android.util.Log.DEBUG)

    private const val CAN_PACKAGE = "com.can.activity"
    private const val CAN_UI_DESCRIPTOR = "com.autoai.canbus.ICanUI"
    private const val CAN_BUS_DESCRIPTOR = "com.autoai.canbus.ICanBus"
    private const val CAN_LISTENER_DESCRIPTOR = "com.autoai.canbus.ICanBusListener"

    private const val TRANSACTION_GET_CAN_SERVICE = 1
    private const val TRANSACTION_REGISTER_LISTENER = 1
    private const val TRANSACTION_GET_CABIN = 14
    private const val TRANSACTION_GET_RADAR = 15
    private const val TRANSACTION_GET_STEER = 16
    private const val TRANSACTION_GET_LIGHT = 17
    private const val TRANSACTION_GET_DASHBOARD = 18

    private const val CALLBACK_HVAC = 1
    private const val CALLBACK_CABIN = 2
    private const val CALLBACK_RADAR = 3
    private const val CALLBACK_STEER = 4
    private const val CALLBACK_LIGHT = 5
    private const val CALLBACK_DASHBOARD = 6
    private const val CALLBACK_TPMS = 7
    private const val CALLBACK_DTC = 8
    private const val CALLBACK_BACK_VIEW = 9
    private const val CALLBACK_RIGHT_VIEW = 10
    private const val CALLBACK_PANORAMIC = 11
    private const val CALLBACK_PARKING_ASSIST = 12
    private const val CALLBACK_AUDIO = 13
    private const val CALLBACK_PROPERTY_LIST = 14
    private const val CALLBACK_DIAGNOSE = 15
    private const val CALLBACK_ALARM = 16
    private const val CALLBACK_CAR_PROPERTIES = 17

    private const val STATUS_OPEN = 1
    private const val DOOR_FRONT_LEFT = 1
    private const val DOOR_FRONT_RIGHT = 1 shl 1
    private const val DOOR_REAR_LEFT = 1 shl 2
    private const val DOOR_REAR_RIGHT = 1 shl 3
    private const val DOOR_TRUNK = 1 shl 4
    private const val DOOR_BONNET = 1 shl 5
    private const val DOOR_SUNROOF = 1 shl 6
    private const val DOOR_ELECTRIC_TRUNK = 1 shl 7

    private const val INVALID_TEMPERATURE_THRESHOLD = -500f
    private const val DASHBOARD_HEARTBEAT_MS = 10_000L
    private const val DEFAULT_CALLBACK_HEARTBEAT_MS = 30_000L
    private const val RAW_CALLBACK_HEARTBEAT_MS = 30_000L
    private const val HVAC_LEADING_INT_COUNT = 24
    private const val HVAC_FLOAT_COUNT = 16
    private const val HVAC_AIRFLOW_INT_COUNT = 10
    private const val HVAC_POWER = 0
    private const val HVAC_AC = 2
    private const val HVAC_MAX_AC = 3
    private const val HVAC_DUAL = 4
    private const val HVAC_RECIRCULATION = 6
    private const val HVAC_AUTO_RECIRCULATION = 7
    private const val HVAC_FRONT_DEMIST = 17
    private const val HVAC_REAR_DEMIST = 18
    private const val HVAC_LEFT_UNIT = 20
    private const val HVAC_RIGHT_UNIT = 21
    private const val HVAC_LEFT_MAX = 0
    private const val HVAC_LEFT_MIN = 1
    private const val HVAC_RIGHT_MAX = 2
    private const val HVAC_RIGHT_MIN = 3
    private const val HVAC_LEFT_TEMP = 10
    private const val HVAC_RIGHT_TEMP = 11
    private const val HVAC_OUTSIDE_TEMP = 14
    private const val HVAC_FRONT_AIRFLOW_MODE = 2
    private const val HVAC_FRONT_FAN = 9
    private const val ALARM_FONT_TITLE = 0
    private const val EXTERIOR_TEMP_MIN_C = -45
    private const val EXTERIOR_TEMP_MAX_C = 65
    private const val AMBIENT_TEMP_OFFSET_C = 40
    private const val AMBIENT_STORED_MIN = -45
    private const val AMBIENT_STORED_MAX = 215
    private const val HEX_PREVIEW_BYTES = 64
    private const val HEX_CHARS_PER_BYTE = 3
    private const val BYTE_MASK = 0xFF
    private const val HEX_SHIFT = 4
    private const val HEX_MASK = 0x0F
    internal const val MAX_RANGE_KM = 2_000
    private const val DASHBOARD_MIN_PARCEL_BYTES = 72
    private const val UNKNOWN_INT = Int.MIN_VALUE
    private const val MAX_ALARM_RESOURCE_CACHE = 256
    private val HEX_CHARS = "0123456789ABCDEF".toCharArray()
}

private fun Parcel.readOptionalInt(): Int =
    if (dataAvail() >= Int.SIZE_BYTES) readInt() else Int.MIN_VALUE

private fun Parcel.readRequiredInt(): Int {
    require(dataAvail() >= Int.SIZE_BYTES) { "truncated int" }
    return readInt()
}

private fun Parcel.readRequiredFloat(): Float {
    require(dataAvail() >= Float.SIZE_BYTES) { "truncated float" }
    return readFloat()
}

private fun Parcel.readRequiredString(): String =
    requireNotNull(readNullableString()) { "missing string" }

private fun Parcel.readNullableString(): String? {
    require(dataAvail() >= Int.SIZE_BYTES) { "truncated string" }
    return readString()
}

private fun Int.validNonNegativeOr(previous: Int): Int =
    if (this >= 0) this else previous

private fun Int.knownOr(previous: Int): Int =
    if (this == Int.MIN_VALUE) previous else this

private fun IntArray.asRadarArray(start: Int): String =
    (start until start + 4).joinToString(prefix = "[", postfix = "]") { index ->
        getOrNull(index)?.asDiagnosticLogValue() ?: "--"
    }

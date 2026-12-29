package com.ruben.launcherruby.hardware.canbus.client

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.JancarStatusDiagnosticData
import com.ruben.launcherruby.hardware.canbus.diagnostics.asBatteryVoltageLogValue
import com.ruben.launcherruby.hardware.canbus.diagnostics.asDiagnosticLogValue
import com.ruben.launcherruby.hardware.canbus.policy.ConnectionGeneration
import com.ruben.launcherruby.hardware.canbus.state.IcarTelemetryReducer
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.hardware.jancar.connection.pingBinderBounded
import com.ruben.launcherruby.hardware.jancar.connection.transactParcel
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Cliente pasivo para com.jancar.services.car.ICar.
 *
 * Uses verified getters and callbacks; never sends MCU/CAN controls.
 */
object JancarCarServiceClient {

    data class CarServiceState(
        val connected: Boolean = false,
        val rpm: Int = UNKNOWN_INT,
        val speed: Int = UNKNOWN_INT,
        val steeringAngle: Int = UNKNOWN_INT,
        val doorMask: Int = UNKNOWN_INT,
        val lightMask: Int = UNKNOWN_INT,
        val headLightOn: Boolean? = null,
        val outsideTempRaw: Int = UNKNOWN_INT,
        val carId: Int = UNKNOWN_INT,
        val carModelConfig: Int = UNKNOWN_INT,
        val powerStatus: Int = UNKNOWN_INT,
        val accOn: Boolean? = null,
        val fastReverse: Boolean? = null,
        val ccdStatus: Int = UNKNOWN_INT,
        val handbrakeStatus: Int = UNKNOWN_INT,
        val batteryVoltage: Float = UNKNOWN_FLOAT,
        val maintenanceDays: Int = UNKNOWN_INT,
        val maintenanceMileage: Int = UNKNOWN_INT,
        val protocolMcuVersion: String = "",
        val protocolCanVersion: String = "",
        val hardwareVersion: String = "",
        val clusterVersion: String = "",
        val vin: String = "",
        val lastSampleAtMs: Long = 0L,
        val lastSpeedAtMs: Long = 0L,
        val lastRpmAtMs: Long = 0L,
        val lastBatteryAtMs: Long = 0L,
        val lastDoorAtMs: Long = 0L,
        val lastLightAtMs: Long = 0L,
        val lastHeadLightAtMs: Long = 0L,
        val lastOutsideTempAtMs: Long = 0L,
        val lastEvent: String = "idle"
    ) {
        val lastBodyAtMs: Long
            get() = maxOf(maxOf(lastDoorAtMs, lastLightAtMs), maxOf(lastHeadLightAtMs, lastOutsideTempAtMs))
    }

    private class BinderDeadException : RuntimeException()

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.carServiceIpc)
    private val wakeDispatcher = DispatcherProvider.io
    private val _state = MutableStateFlow(CarServiceState())
    val state: StateFlow<CarServiceState> = _state.asStateFlow()
    private val snapshotInFlight = AtomicBoolean(false)
    private val diagnosticLogLock = Any()
    private var lastLoggedCanBoxInfo = ""
    private val sampleLogGate = com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate(
        DIAGNOSTIC_LOG_HEARTBEAT_MS
    )

    @Volatile
    private var bound = false
    @Volatile
    private var binder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null
    private var appContext: Context? = null
    private var pollJob: Job? = null
    private var wakeProbe: Job? = null
    private var callbackRegistrationJob: Job? = null
    @Volatile private var powerAwake = true
    @Volatile private var powerRevision = 0L
    private var callbacksRegistered = false
    private var callbackRegistrationMask = 0
    @Volatile private var metadataBinder: IBinder? = null
    @Volatile private var metadataReadAtMs = 0L
    private val bindingLock = Any()
    private val serviceBindingLock = Any()
    private val snapshotLock = Any()
    private val stateLock = Any()
    private enum class Signal { SPEED, RPM, STEERING, BATTERY, DOOR, LIGHT, HEADLIGHT, OUTSIDE_TEMP, ACC, REVERSE }
    private val pushedSignals = java.util.EnumSet.noneOf(Signal::class.java)
    private val generation = ConnectionGeneration()
    private val reconnect: ServiceReconnectController = ServiceReconnectController.onScope(
        scope = scope,
        keepRetryingWhileEnabled = true,
        onScheduled = { delayMs, reason ->
            CanBusDiagnosticLogger.log(
                "ICAR_RECONNECT_SCHEDULED reason=${reason ?: "unknown"} delayMs=$delayMs"
            )
        },
        reconnect = {
            val context = appContext ?: return@onScope
            synchronized(serviceBindingLock) {
                val shouldUnbind = synchronized(bindingLock) {
                    if (!powerAwake) return@onScope
                    val hadBound = bound
                    bound = false
                    invalidateBinder()
                    hadBound
                }
                if (shouldUnbind) runCatching { context.unbindService(connection) }
                start(context)
            }
        }
    )
    // ICarCallback.Stub que implementamos nosotros: el CarService transacta contra
    // este Binder para empujar cambios (event-driven) en vez de que sondeemos. Códigos
    // y orden de lectura verificados en ICarCallback.java (Stub.onTransact). Alimenta el
    // mismo _state que el poll → aditivo y sin regresión: si el firmware no empuja, el
    // poll sigue cubriendo. onDoorChanged trae changeMask+statusMask (qué puerta cambió).
    private var carCallback: IBinder? = null

    private fun createCallback(service: IBinder, token: Long) = object : Binder() {
        init { attachInterface(null, ICAR_CALLBACK_DESCRIPTOR) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(ICAR_CALLBACK_DESCRIPTOR)
                return true
            }
            return runCatching {
                synchronized(bindingLock) {
                    if (!powerAwake || binder !== service || !generation.isCurrent(token)) {
                        reply?.writeNoException()
                        return@runCatching true
                    }
                    when (code) {
                        CB_ACC_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); pushAcc(data.readInt() != 0) }
                        CB_DOOR_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); data.readInt(); pushDoor(data.readInt()) }
                        CB_LIGHT_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); data.readInt(); pushLight(data.readInt()) }
                        CB_HEAD_LIGHT_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); pushHeadLight(data.readInt() != 0) }
                        CB_OUTSIDE_TEMP_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); pushOutsideTemp(data.readInt()) }
                        CB_REAL_TIME_INFO_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); pushRealTime(data.readInt(), data.readFloat()) }
                        CB_EXTRA_STATE_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); pushExtraState(data.readInt(), data.readFloat()) }
                        CB_FAST_REVERSE_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); pushFastReverse(data.readInt() != 0) }
                        else -> return@runCatching super.onTransact(code, data, reply, flags)
                    }
                    reply?.writeNoException()
                    true
                }
            }.getOrElse { error ->
                CanBusDiagnosticLogger.log("ICAR_CALLBACK_ERROR code=$code ${error.javaClass.simpleName}:${error.message}")
                reply?.writeNoException()
                true
            }
        }
    }

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            CanBusDiagnosticLogger.log("ICAR_SERVICE_CONNECTED component=$name")
            val callback = synchronized(bindingLock) {
                if (!powerAwake) return
                reconnect.cancelPending()
                if (!installBinder(service)) {
                    publishConnection(false, "binder_link_failed")
                    scheduleReconnect("setup_error")
                    return
                }
                reconnect.connected()
                publishConnection(true, "service_connected")
                startPolling()
                carCallback
            } ?: return
            launchCallbackRegistration(service, callback)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            CanBusDiagnosticLogger.log("ICAR_SERVICE_DISCONNECTED component=$name")
            synchronized(bindingLock) {
                generation.invalidate()
                invalidateBinderLocked()
                publishConnection(false, "service_disconnected")
                scheduleReconnect("service_disconnected")
            }
        }

        override fun onBindingDied(name: ComponentName) {
            CanBusDiagnosticLogger.log("ICAR_BINDING_DIED component=$name")
            releaseDeadBinding("binding_died")
        }

        override fun onNullBinding(name: ComponentName) {
            CanBusDiagnosticLogger.log("ICAR_NULL_BINDING component=$name")
            releaseDeadBinding("null_binding")
        }

        private fun releaseDeadBinding(event: String) {
            scope.launch {
                synchronized(serviceBindingLock) {
                    val shouldUnbind = synchronized(bindingLock) {
                        generation.invalidate()
                        invalidateBinderLocked()
                        val hadBound = bound
                        bound = false
                        publishConnection(false, event)
                        scheduleReconnect(event)
                        hadBound
                    }
                    if (shouldUnbind) runCatching { appContext?.unbindService(connection) }
                }
            }
        }
    }

    fun start(context: Context) {
        val contextApp = context.applicationContext
        synchronized(serviceBindingLock) {
            val shouldBind = synchronized(bindingLock) {
                appContext = contextApp
                if (!powerAwake || bound) return
                bound = true
                true
            }
            if (!shouldBind) return
            val intent = Intent(SERVICE_ACTION).setComponent(ComponentName(SERVICE_PACKAGE, SERVICE_CLASS))
            val accepted = runCatching {
                contextApp.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            }.onFailure { error ->
                CanBusDiagnosticLogger.log("ICAR_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
            }.getOrDefault(false)
            synchronized(bindingLock) {
                if (!accepted) bound = false
                publishConnection(false, if (accepted) "binding_requested" else "bind_failed")
                CanBusDiagnosticLogger.log("ICAR_BIND_REQUEST accepted=$accepted component=$SERVICE_PACKAGE/$SERVICE_CLASS")
                if (!accepted) scheduleReconnect("bind_failed")
            }
        }
    }

    private fun installBinder(service: IBinder): Boolean {
        if (!powerAwake) return false
        invalidateBinderLocked()
        val currentGeneration = generation.next()
        val recipient = IBinder.DeathRecipient {
            synchronized(bindingLock) {
                if (binder !== service || !generation.consumeIfCurrent(currentGeneration)) return@DeathRecipient
                binder = null
                deathRecipient = null
                invalidateBinderLocked()
                CanBusDiagnosticLogger.log("ICAR_BINDER_DIED")
                publishConnection(false, "binder_died")
                scheduleReconnect("binder_died")
            }
        }
        return runCatching {
            service.linkToDeath(recipient, 0)
            binder = service
            deathRecipient = recipient
            carCallback = createCallback(service, currentGeneration)
            true
        }.getOrElse { error ->
            generation.invalidate()
            CanBusDiagnosticLogger.log(
                "ICAR_LINK_ERROR ${error.javaClass.simpleName}:${error.message}"
            )
            false
        }
    }

    private fun invalidateBinder() = synchronized(bindingLock) {
        generation.invalidate()
        invalidateBinderLocked()
    }

    private fun invalidateBinderLocked() {
        val current = binder
        val recipient = deathRecipient
        if (current != null && recipient != null) {
            runCatching { current.unlinkToDeath(recipient, 0) }
        }
        binder = null
        deathRecipient = null
        carCallback = null
        callbacksRegistered = false
        callbackRegistrationMask = 0
        metadataBinder = null
        metadataReadAtMs = 0L
        pollJob?.cancel()
        pollJob = null
        callbackRegistrationJob?.cancel()
        callbackRegistrationJob = null
    }

    private fun handleDeadBinder(service: IBinder) {
        synchronized(bindingLock) {
            if (binder !== service) return
            generation.invalidate()
            invalidateBinderLocked()
            publishConnection(false, "dead_object")
            scheduleReconnect("dead_object")
        }
    }

    internal fun setPowerAwake(context: Context, awake: Boolean): Unit = synchronized(bindingLock) {
        if (powerAwake == awake) return@synchronized
        powerAwake = awake
        val revision = ++powerRevision
        reconnect.setEnabled(awake)
        pollJob?.cancel()
        pollJob = null
        wakeProbe?.cancel()
        wakeProbe = null
        callbackRegistrationJob?.cancel()
        callbackRegistrationJob = null
        if (!awake) {
            metadataBinder = null
            synchronized(stateLock) { _state.value = CarServiceState(lastEvent = "power_suspended") }
            return@synchronized
        }
        reconnect.connected()
        val service = binder
        val callback = carCallback
        if (service == null || callback == null) {
            rebindAfterWake(context)
            return@synchronized
        }
        // shortcut: no verified OEM unregister; retain one healthy listener across STR, revisit with an OEM contract.
        fun isCurrentWake() = powerAwake && powerRevision == revision && binder === service && carCallback === callback
        wakeProbe = scope.launch(wakeDispatcher) {
            if (!synchronized(bindingLock) { isCurrentWake() }) return@launch
            val alive = service.pingBinderBounded()
            synchronized(bindingLock) {
                if (!isCurrentWake()) return@launch
                if (alive) {
                    publishConnection(true, "power_resumed")
                    if (!callbacksRegistered) launchCallbackRegistration(service, callback)
                    startPolling()
                } else {
                    rebindAfterWake(context)
                }
            }
        }
    }

    private fun rebindAfterWake(context: Context) {
        val app = context.applicationContext
        scope.launch {
            synchronized(serviceBindingLock) {
                val shouldUnbind = synchronized(bindingLock) {
                    val hadBound = bound
                    bound = false
                    invalidateBinder()
                    hadBound
                }
                if (shouldUnbind) runCatching { app.unbindService(connection) }
                start(app)
            }
        }
    }

    private fun scheduleReconnect(reason: String): Unit = synchronized(bindingLock) {
        if (!powerAwake) return@synchronized
        reconnect.schedule(reason)
    }

    fun captureSnapshot() {
        scope.launch { runSnapshotIfIdle() }
    }

    private fun runSnapshotIfIdle() {
        if (!snapshotInFlight.compareAndSet(false, true)) return
        try {
            readSnapshot()
        } finally {
            snapshotInFlight.set(false)
        }
    }

    internal fun resetDiagnosticLogGate() = synchronized(diagnosticLogLock) {
        lastLoggedCanBoxInfo = ""
        sampleLogGate.reset()
    }

    private fun logDiagnosticSnapshot(state: CarServiceState) = synchronized(diagnosticLogLock) {
        if (!CanBusDiagnosticLogger.state.value.active) return
        val info = "carId=${state.carId.asDiagnosticLogValue()} " +
            "carModelConfig=${state.carModelConfig.asDiagnosticLogValue()} " +
            "powerStatus=${state.powerStatus.asDiagnosticLogValue()} " +
            "accOn=${state.accOn?.toString() ?: "--"} " +
            "fastReverse=${state.fastReverse?.toString() ?: "--"} " +
            "ccd=${state.ccdStatus.asDiagnosticLogValue()} " +
            "handbrake=${state.handbrakeStatus.asDiagnosticLogValue()} " +
            "battery=${state.batteryVoltage.asBatteryVoltageLogValue()} " +
            "maintenanceDays=${state.maintenanceDays.asDiagnosticLogValue()} " +
            "maintenanceMileage=${state.maintenanceMileage.asDiagnosticLogValue()} " +
            "protocolMcu=${state.protocolMcuVersion.ifBlank { "--" }} " +
            "protocolCan=${state.protocolCanVersion.ifBlank { "--" }} " +
            "hardware=${state.hardwareVersion.ifBlank { "--" }} " +
            "cluster=${state.clusterVersion.ifBlank { "--" }} " +
            "vinPresent=${state.vin.isNotBlank()}"
        if (info != lastLoggedCanBoxInfo) {
            lastLoggedCanBoxInfo = info
            CanBusDiagnosticLogger.log("ICAR_CANBOX_INFO $info")
        }
        val sample = JancarStatusDiagnosticData(
            powerStatus = state.powerStatus,
            accOn = state.accOn,
            fastReverse = state.fastReverse,
            ccdStatus = state.ccdStatus,
            handbrakeStatus = state.handbrakeStatus
        ).toStatusLog()
        val raw = android.util.Log.isLoggable("BBird_CanRaw", android.util.Log.DEBUG)
        val decision = sampleLogGate.evaluate(sample, SystemClock.elapsedRealtime(), raw)
        if (decision.shouldLog) {
            CanBusDiagnosticLogger.log(
                "PSA_STATUS source=icar_cache validation=unvalidated $sample suppressed=${decision.suppressed}"
            )
        }
    }

    private fun startPolling() = synchronized(bindingLock) {
        if (!powerAwake || binder == null || pollJob?.isActive == true) return
        pollJob = scope.launch {
            var sampledBinder: IBinder? = null
            while (isActive) {
                // Una excepción no atrapada en readSnapshot (p.ej. reply mal formado) mataría
                // este coroutine; con SupervisorJob a nivel de scope NO se reinicia, y el rebind
                // solo se dispara ante binder death — no ante un crash del loop. Resultado: la
                // telemetría ICar (rpm/velocidad/puertas/temp) se detendría en silencio para
                // siempre. Atrapar aquí mantiene el poll vivo ante una muestra mala puntual.
                // Mismo criterio que JancarMediaSourceClient.readSource().
                try {
                    val current = binder
                    if (current != null && (current !== sampledBinder || _state.subscriptionCount.value > 0 ||
                            CanBusDiagnosticLogger.isAcceptingEvents)) {
                        runSnapshotIfIdle()
                        sampledBinder = current
                    }
                } catch (error: Exception) {
                    CanBusDiagnosticLogger.log("ICAR_POLL_ERROR ${error.javaClass.simpleName}:${error.message}")
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private class SnapshotSession(val service: IBinder, val revision: Long, val callback: IBinder?) {
        fun isCurrent() = powerAwake && powerRevision == revision && binder === service && carCallback === callback
    }

    private fun readSnapshot(): Unit = synchronized(snapshotLock) {
        val snapshot = synchronized(bindingLock) {
            if (!powerAwake) return
            SnapshotSession(binder ?: return, powerRevision, carCallback)
        }
        val startedAtMs = SystemClock.elapsedRealtime()
        synchronized(stateLock) { pushedSignals.clear() }
        val readMetadata = metadataBinder !== snapshot.service ||
            startedAtMs - metadataReadAtMs >= METADATA_INTERVAL_MS
        try {
            val next = snapshot.readDecodedSnapshot(readMetadata, startedAtMs) ?: return
            val merged = publishSnapshot(next, snapshot, readMetadata, startedAtMs) ?: return
            logDiagnosticSnapshot(merged)
        } catch (_: BinderDeadException) {
            return
        }
    }

    private fun SnapshotSession.readDecodedSnapshot(readMetadata: Boolean, startedAtMs: Long): CarServiceState? {
        val rpmRaw = readRealTimeInfo(REALTIME_RPM)
        val speedRaw = readRealTimeInfo(REALTIME_SPEED)
        val steerRaw = readRealTimeInfo(REALTIME_STEERING)
        val doorMaskRaw = readIntOrNull(TRANSACTION_GET_DOOR_STATUS_MASK)
        val lightMaskRaw = readIntOrNull(TRANSACTION_GET_LIGHT_STATUS_MASK)
        val headLight = readBoolean(TRANSACTION_GET_HEAD_LIGHT_STATUS)
        val outsideTempRawValue = readIntOrNull(TRANSACTION_GET_OUTSIDE_TEMP_RAW_VALUE)
        val previous = _state.value
        val carIdRaw = readMetadataInt(TRANSACTION_GET_CAR_ID, readMetadata)
        val carModelConfigRaw = readMetadataInt(TRANSACTION_GET_CAR_MODEL_CONFIG, readMetadata)
        val powerStatusRaw = readIntOrNull(TRANSACTION_GET_POWER_STATUS)
        val accOn = readBoolean(TRANSACTION_IS_ACC_ON)
        val fastReverse = readBoolean(TRANSACTION_IS_IN_FAST_REVERSE)
        val ccdStatusRaw = readIntOrNull(TRANSACTION_GET_CCD_STATUS)
        val handbrakeStatusRaw = readIntOrNull(TRANSACTION_GET_HANDBRAKE_STATUS)
        // getExtraState(0) = tensión de batería. El MCU la emite como raw/100 V
        // (CIS_V2.processExtraCarState); sentinel de desconocido = -1.0f. Camino MCU,
        // independiente del decode PSA sellado, así que puede venir poblada en el C4.
        val batteryRaw = readExtraState(EXTRA_STATE_BATTERY_VOLTAGE)
        val maintenanceDaysRaw = readMetadataInt(TRANSACTION_GET_MAINTENANCE_DAYS, readMetadata)
        val maintenanceMileageRaw = readMetadataInt(TRANSACTION_GET_MAINTENANCE_MILEAGE, readMetadata)
        val protocolMcuVerRaw = readMetadataString(TRANSACTION_GET_PROTOCOL_MCU_VERSION, readMetadata)
        val protocolCanVerRaw = readMetadataString(TRANSACTION_GET_PROTOCOL_CAN_VERSION, readMetadata)
        val hardwareVerRaw = readMetadataString(TRANSACTION_GET_HARDWARE_VERSION_STRING, readMetadata)
        val clusterVerRaw = readMetadataString(TRANSACTION_GET_CLUSTER_VERSION, readMetadata)
        val vinRaw = readMetadataString(TRANSACTION_GET_CAR_VIN, readMetadata)
        if (!synchronized(bindingLock) { isCurrent() }) return null

        val anyLiveReply = rpmRaw != null || speedRaw != null || steerRaw != null ||
            doorMaskRaw != null || lightMaskRaw != null || headLight != null ||
            outsideTempRawValue != null || powerStatusRaw != null || accOn != null ||
            fastReverse != null || ccdStatusRaw != null || handbrakeStatusRaw != null ||
            batteryRaw != null || carIdRaw != null || carModelConfigRaw != null ||
            maintenanceDaysRaw != null || maintenanceMileageRaw != null ||
            protocolMcuVerRaw != null || protocolCanVerRaw != null ||
            hardwareVerRaw != null || clusterVerRaw != null || vinRaw != null
        if (!anyLiveReply) return null

        val rpm = rpmRaw.toTelemetryInt()
        val speed = speedRaw.toTelemetryInt()
        // Only the getter uses -1 for absence; a pushed -1 degree angle is valid.
        val steer = steerRaw.takeUnless { it == -1f }.toSteeringInt()
        val doorMask = doorMaskRaw ?: UNKNOWN_INT
        val lightMask = lightMaskRaw ?: UNKNOWN_INT
        val outsideTemp = outsideTempRawValue ?: UNKNOWN_INT
        val carId = carIdRaw ?: previous.carId
        val carModelConfig = carModelConfigRaw ?: previous.carModelConfig
        val powerStatus = powerStatusRaw ?: UNKNOWN_INT
        val ccdStatus = ccdStatusRaw ?: UNKNOWN_INT
        val handbrakeStatus = handbrakeStatusRaw ?: UNKNOWN_INT
        val batteryVoltage = batteryRaw.toBatteryVoltage()
        val maintenanceDays = maintenanceDaysRaw ?: previous.maintenanceDays
        val maintenanceMileage = maintenanceMileageRaw ?: previous.maintenanceMileage
        val protocolMcuVersion = protocolMcuVerRaw ?: previous.protocolMcuVersion
        val protocolCanVersion = protocolCanVerRaw ?: previous.protocolCanVersion
        val hardwareVersion = hardwareVerRaw ?: previous.hardwareVersion
        val clusterVersion = clusterVerRaw ?: previous.clusterVersion
        val vin = vinRaw ?: previous.vin

        val hasData = rpm != UNKNOWN_INT ||
            speed != UNKNOWN_INT ||
            doorMask != UNKNOWN_INT ||
            lightMask != UNKNOWN_INT ||
            headLight != null ||
            outsideTemp != UNKNOWN_INT ||
            carId != UNKNOWN_INT ||
            carModelConfig != UNKNOWN_INT ||
            powerStatus != UNKNOWN_INT ||
            accOn != null ||
            fastReverse != null ||
            ccdStatus != UNKNOWN_INT ||
            handbrakeStatus != UNKNOWN_INT ||
            batteryVoltage.isFinite() ||
            maintenanceDays != UNKNOWN_INT ||
            maintenanceMileage != UNKNOWN_INT ||
            protocolMcuVersion.isNotBlank() ||
            protocolCanVersion.isNotBlank() ||
            hardwareVersion.isNotBlank() ||
            clusterVersion.isNotBlank() ||
            vin.isNotBlank()
        if (!hasData) return null

        val sampledAtMs = startedAtMs
        return CarServiceState(
            connected = true,
            rpm = rpm,
            speed = speed,
            steeringAngle = steer,
            doorMask = doorMask,
            lightMask = lightMask,
            headLightOn = headLight,
            outsideTempRaw = outsideTemp,
            carId = carId,
            carModelConfig = carModelConfig,
            powerStatus = powerStatus,
            accOn = accOn,
            fastReverse = fastReverse,
            ccdStatus = ccdStatus,
            handbrakeStatus = handbrakeStatus,
            batteryVoltage = batteryVoltage,
            maintenanceDays = maintenanceDays,
            maintenanceMileage = maintenanceMileage,
            protocolMcuVersion = protocolMcuVersion,
            protocolCanVersion = protocolCanVersion,
            hardwareVersion = hardwareVersion,
            clusterVersion = clusterVersion,
            vin = vin,
            lastSampleAtMs = sampledAtMs,
            lastSpeedAtMs = if (speed >= 0) sampledAtMs else previous.lastSpeedAtMs,
            lastRpmAtMs = if (rpm >= 0) sampledAtMs else previous.lastRpmAtMs,
            lastBatteryAtMs = if (batteryVoltage.isFinite()) sampledAtMs else previous.lastBatteryAtMs,
            lastEvent = "sample"
        )
    }

    private fun publishSnapshot(next: CarServiceState, snapshot: SnapshotSession,
        readMetadata: Boolean, startedAtMs: Long): CarServiceState? = synchronized(bindingLock) {
        if (!snapshot.isCurrent()) return null
        if (readMetadata) {
            metadataBinder = snapshot.service
            metadataReadAtMs = startedAtMs
        }
        synchronized(stateLock) {
            val current = _state.value
            val keepSpeed = Signal.SPEED in pushedSignals || next.speed == UNKNOWN_INT
            val keepRpm = Signal.RPM in pushedSignals || next.rpm == UNKNOWN_INT
            val keepBattery = Signal.BATTERY in pushedSignals || !next.batteryVoltage.isFinite()
            val keepDoor = Signal.DOOR in pushedSignals || next.doorMask == UNKNOWN_INT
            val keepLight = Signal.LIGHT in pushedSignals || next.lightMask == UNKNOWN_INT
            val keepHeadLight = Signal.HEADLIGHT in pushedSignals || next.headLightOn == null
            val keepOutsideTemp = Signal.OUTSIDE_TEMP in pushedSignals || next.outsideTempRaw == UNKNOWN_INT
            next.copy(
                speed = if (keepSpeed) current.speed else next.speed,
                rpm = if (keepRpm) current.rpm else next.rpm,
                steeringAngle = if (Signal.STEERING in pushedSignals) current.steeringAngle else next.steeringAngle,
                batteryVoltage = if (keepBattery) current.batteryVoltage else next.batteryVoltage,
                doorMask = if (keepDoor) current.doorMask else next.doorMask,
                lightMask = if (keepLight) current.lightMask else next.lightMask,
                headLightOn = if (keepHeadLight) current.headLightOn else next.headLightOn,
                outsideTempRaw = if (keepOutsideTemp) current.outsideTempRaw else next.outsideTempRaw,
                accOn = if (Signal.ACC in pushedSignals || next.accOn == null) current.accOn else next.accOn,
                fastReverse = if (Signal.REVERSE in pushedSignals || next.fastReverse == null) current.fastReverse else next.fastReverse,
                lastSampleAtMs = maxOf(current.lastSampleAtMs, next.lastSampleAtMs),
                lastSpeedAtMs = if (keepSpeed) current.lastSpeedAtMs else next.lastSpeedAtMs,
                lastRpmAtMs = if (keepRpm) current.lastRpmAtMs else next.lastRpmAtMs,
                lastBatteryAtMs = if (keepBattery) current.lastBatteryAtMs else next.lastBatteryAtMs,
                lastDoorAtMs = if (keepDoor) current.lastDoorAtMs else startedAtMs,
                lastLightAtMs = if (keepLight) current.lastLightAtMs else startedAtMs,
                lastHeadLightAtMs = if (keepHeadLight) current.lastHeadLightAtMs else startedAtMs,
                lastOutsideTempAtMs = if (keepOutsideTemp) current.lastOutsideTempAtMs
                    else if (IcarTelemetryReducer.decodeOutsideTempC(next.outsideTempRaw) != null) startedAtMs else 0L
            ).also { _state.value = it }
        }
    }

    private fun launchCallbackRegistration(service: IBinder, callback: IBinder) {
        synchronized(bindingLock) {
            if (!powerAwake || binder !== service || carCallback !== callback || callbacksRegistered) return
            callbackRegistrationJob?.cancel()
            callbackRegistrationJob = scope.launch {
                registerCarCallbacks(service, callback)
            }
        }
    }

    private suspend fun registerCarCallbacks(service: IBinder, callback: IBinder) {
        var attempt = 0
        while (currentCoroutineContext().isActive && attempt <= 2) {
            val session = synchronized(bindingLock) {
                if (!powerAwake || binder !== service || carCallback !== callback || callbacksRegistered) return
                SnapshotSession(service, powerRevision, callback)
            }
            runCatching {
                intArrayOf(0, REALTIME_SPEED, REALTIME_RPM, REALTIME_STEERING).forEachIndexed { index, id ->
                    val bit = 1 shl index
                    val missing = synchronized(bindingLock) {
                        if (!session.isCurrent()) return@runCatching
                        callbackRegistrationMask and bit == 0
                    }
                    if (!missing) return@forEachIndexed
                    val code = if (index == 0) TRANSACTION_REGISTER_CALLBACK else TRANSACTION_REGISTER_REAL_TIME_INFO
                    val ok = callCar(service, code, write = { data ->
                        if (index != 0) data.writeInt(id)
                        data.writeStrongBinder(callback)
                    }, snapshot = session) { Unit } != null
                    if (ok) {
                        synchronized(bindingLock) {
                            if (binder === service && carCallback === callback) callbackRegistrationMask = callbackRegistrationMask or bit
                        }
                    }
                }
                val complete = synchronized(bindingLock) { callbackRegistrationMask == 0b1111 }
                if (complete) CanBusDiagnosticLogger.log("ICAR_CALLBACKS_REGISTERED")
            }.onFailure { error ->
                CanBusDiagnosticLogger.log(
                    "ICAR_CALLBACK_REGISTER_ERROR ${error.javaClass.simpleName}:${error.message}"
                )
            }
            val shouldDelayRetry = synchronized(bindingLock) {
                if (binder !== service || carCallback !== callback) return
                callbacksRegistered = callbackRegistrationMask == 0b1111
                if (!powerAwake || callbacksRegistered) return
                if (powerRevision == session.revision) {
                    attempt++
                    attempt <= 2
                } else {
                    false
                }
            }
            if (shouldDelayRetry) delay(1_000L)
        }
    }

    private fun pushRealTime(id: Int, value: Float) {
        val v = if (id == REALTIME_STEERING) value.toSteeringInt() else value.toTelemetryInt()
        if (v == UNKNOWN_INT) return
        val now = SystemClock.elapsedRealtime()
        val signal = when (id) {
            REALTIME_SPEED -> Signal.SPEED
            REALTIME_RPM -> Signal.RPM
            REALTIME_STEERING -> Signal.STEERING
            else -> return
        }
        updateSignal(signal) {
            when (id) {
                REALTIME_SPEED -> it.copy(
                    connected = true, speed = v, lastSampleAtMs = now,
                    lastSpeedAtMs = now, lastEvent = "push_speed"
                )
                REALTIME_RPM -> it.copy(connected = true, rpm = v, lastSampleAtMs = now, lastRpmAtMs = now, lastEvent = "push_rpm")
                REALTIME_STEERING -> it.copy(connected = true, steeringAngle = v, lastSampleAtMs = now, lastEvent = "push_steer")
                else -> it
            }
        }
    }

    private fun pushExtraState(id: Int, value: Float) {
        if (id != EXTRA_STATE_BATTERY_VOLTAGE) return
        val volts = value.toBatteryVoltage()
        if (!volts.isFinite()) return
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.BATTERY) { it.copy(connected = true, batteryVoltage = volts, lastSampleAtMs = now, lastBatteryAtMs = now, lastEvent = "push_battery") }
    }

    private fun pushDoor(statusMask: Int) {
        if (statusMask == UNKNOWN_INT) return
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.DOOR) { it.copy(connected = true, doorMask = statusMask, lastSampleAtMs = now, lastDoorAtMs = now, lastEvent = "push_door") }
    }

    private fun pushLight(statusMask: Int) {
        if (statusMask == UNKNOWN_INT) return
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.LIGHT) { it.copy(connected = true, lightMask = statusMask, lastSampleAtMs = now, lastLightAtMs = now, lastEvent = "push_light") }
    }

    private fun pushHeadLight(on: Boolean) {
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.HEADLIGHT) { it.copy(connected = true, headLightOn = on, lastSampleAtMs = now, lastHeadLightAtMs = now, lastEvent = "push_headlight") }
    }

    private fun pushOutsideTemp(raw: Int) {
        val now = SystemClock.elapsedRealtime()
        val validAtMs = if (IcarTelemetryReducer.decodeOutsideTempC(raw) != null) now else 0L
        updateSignal(Signal.OUTSIDE_TEMP) { it.copy(connected = true, outsideTempRaw = raw,
            lastSampleAtMs = now, lastOutsideTempAtMs = validAtMs, lastEvent = "push_outtemp") }
    }

    private fun pushAcc(on: Boolean) {
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.ACC) { it.copy(connected = true, accOn = on, lastSampleAtMs = now, lastEvent = "push_acc") }
    }

    private fun pushFastReverse(on: Boolean) {
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.REVERSE) { it.copy(connected = true, fastReverse = on, lastSampleAtMs = now, lastEvent = "push_fastrev") }
    }

    private fun updateSignal(signal: Signal, transform: (CarServiceState) -> CarServiceState) = synchronized(stateLock) {
        pushedSignals.add(signal)
        _state.update(transform)
    }

    private fun SnapshotSession.readRealTimeInfo(id: Int): Float? =
        callCar(service, TRANSACTION_GET_REAL_TIME_INFO, write = { it.writeInt(id) }, snapshot = this) { it.readFloat() }

    private fun SnapshotSession.readExtraState(id: Int): Float? =
        callCar(service, TRANSACTION_GET_EXTRA_STATE, write = { it.writeInt(id) }, snapshot = this) { it.readFloat() }

    private fun SnapshotSession.readIntOrNull(code: Int): Int? =
        callCar(service, code, snapshot = this) { it.readInt() }

    private fun SnapshotSession.readMetadataInt(code: Int, enabled: Boolean): Int? =
        if (enabled) readIntOrNull(code) else null

    private fun SnapshotSession.readMetadataString(code: Int, enabled: Boolean): String? =
        if (enabled) readString(code) else null

    private fun SnapshotSession.readBoolean(code: Int): Boolean? =
        callCar(service, code, snapshot = this) { it.readInt() != 0 }

    private fun SnapshotSession.readString(code: Int): String? =
        callCar(service, code, snapshot = this) { it.readString().orEmpty() }

    private inline fun <T> callCar(
        service: IBinder,
        code: Int,
        noinline write: (Parcel) -> Unit = {},
        snapshot: SnapshotSession? = null,
        crossinline read: (Parcel) -> T
    ): T? {
        // Admit each IPC against its session without holding bindingLock across Binder.
        if (snapshot != null) {
            if (!synchronized(bindingLock) { snapshot.isCurrent() }) return null
        } else if (!powerAwake) return null
        return service.transactParcel(
            descriptor = CAR_DESCRIPTOR,
            code = code,
            onDeadObject = {
                handleDeadBinder(service)
                throw BinderDeadException()
            },
            onError = { error ->
                CanBusDiagnosticLogger.log("ICAR_READ_ERROR code=$code ${error.javaClass.simpleName}:${error.message}")
            },
            write = write,
            read = read
        )
    }

    private fun publishConnection(connected: Boolean, event: String) = synchronized(stateLock) {
        if (connected && !powerAwake) return@synchronized
        _state.update {
            if (!connected) CarServiceState(lastEvent = event)
            else it.copy(connected = true, lastEvent = event)
        }
    }

    private fun Float?.toTelemetryInt(): Int =
        this?.takeIf { it.isFinite() && it >= 0f }?.toInt() ?: UNKNOWN_INT

    private fun Float?.toSteeringInt(): Int =
        this?.takeIf { it.isFinite() && it > Int.MIN_VALUE.toFloat() && it < Int.MAX_VALUE.toFloat() }
            ?.toInt() ?: UNKNOWN_INT

    // Descarta el sentinel -1.0f y floats fuera de una banda física realista
    // (batería 12V: reposo ~11-13V, en marcha ~13-15V; se deja holgura para arranque).
    private fun Float?.toBatteryVoltage(): Float =
        this?.takeIf { it.isFinite() && it in BATTERY_MIN_V..BATTERY_MAX_V } ?: UNKNOWN_FLOAT

    private const val SERVICE_PACKAGE = "com.jancar.services"
    private const val SERVICE_CLASS = "com.jancar.services.car.CarService"
    private const val SERVICE_ACTION = "com.jancar.services.action.car"
    private const val CAR_DESCRIPTOR = "com.jancar.services.car.ICar"
    private const val ICAR_CALLBACK_DESCRIPTOR = "com.jancar.services.car.ICarCallback"
    private const val INTERFACE_TRANSACTION = 1598968902

    private const val TRANSACTION_GET_PROTOCOL_MCU_VERSION = 1
    private const val TRANSACTION_GET_CAR_ID = 2
    private const val TRANSACTION_REGISTER_CALLBACK = 3
    private const val TRANSACTION_REGISTER_REAL_TIME_INFO = 5
    private const val TRANSACTION_GET_REAL_TIME_INFO = 9
    private const val TRANSACTION_GET_EXTRA_STATE = 26
    private const val DIAGNOSTIC_LOG_HEARTBEAT_MS = 30_000L

    // Códigos de ICarCallback.Stub (el servicio transacta contra nuestro Binder).
    private const val CB_ACC_CHANGED = 2
    private const val CB_DOOR_CHANGED = 5
    private const val CB_LIGHT_CHANGED = 6
    private const val CB_HEAD_LIGHT_CHANGED = 7
    private const val CB_OUTSIDE_TEMP_CHANGED = 9
    private const val CB_REAL_TIME_INFO_CHANGED = 13
    private const val CB_EXTRA_STATE_CHANGED = 14
    private const val CB_FAST_REVERSE_CHANGED = 24
    private const val TRANSACTION_GET_CCD_STATUS = 10
    private const val TRANSACTION_GET_HANDBRAKE_STATUS = 11
    private const val TRANSACTION_GET_DOOR_STATUS_MASK = 12
    private const val TRANSACTION_GET_LIGHT_STATUS_MASK = 13
    private const val TRANSACTION_GET_HEAD_LIGHT_STATUS = 14
    private const val TRANSACTION_GET_OUTSIDE_TEMP_RAW_VALUE = 24
    private const val TRANSACTION_IS_IN_FAST_REVERSE = 30
    private const val TRANSACTION_GET_MAINTENANCE_MILEAGE = 38
    private const val TRANSACTION_GET_MAINTENANCE_DAYS = 39
    private const val TRANSACTION_GET_CAR_VIN = 40
    private const val TRANSACTION_IS_ACC_ON = 52
    private const val TRANSACTION_GET_HARDWARE_VERSION_STRING = 53
    private const val TRANSACTION_GET_CAR_MODEL_CONFIG = 62
    private const val TRANSACTION_GET_CLUSTER_VERSION = 63
    private const val TRANSACTION_GET_POWER_STATUS = 65
    private const val TRANSACTION_GET_PROTOCOL_CAN_VERSION = 66

    private const val REALTIME_SPEED = 1
    private const val REALTIME_RPM = 3
    private const val REALTIME_STEERING = 4
    private const val EXTRA_STATE_BATTERY_VOLTAGE = 0
    private const val BATTERY_MIN_V = 6f
    private const val BATTERY_MAX_V = 32f
    private const val POLL_INTERVAL_MS = 1_000L
    private const val METADATA_INTERVAL_MS = 60_000L
    private const val UNKNOWN_INT = Int.MIN_VALUE
    private val UNKNOWN_FLOAT = Float.NaN
}

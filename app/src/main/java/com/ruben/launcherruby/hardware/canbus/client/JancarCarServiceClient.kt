package com.ruben.launcherruby.hardware.canbus.client

import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.canbus.diagnostics.JancarStatusDiagnosticData
import com.ruben.launcherruby.hardware.canbus.diagnostics.asBatteryVoltageLogValue
import com.ruben.launcherruby.hardware.canbus.policy.BinderReconnectGate
import com.ruben.launcherruby.hardware.canbus.policy.ConnectionGeneration
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
        val lastEvent: String = "idle"
    )

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.telemetry)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val wakeDispatcher = DispatcherProvider.io.limitedParallelism(1)
    private val _state = MutableStateFlow(CarServiceState())
    val state: StateFlow<CarServiceState> = _state.asStateFlow()

    @Volatile
    private var bound = false
    @Volatile
    private var binder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null
    private var appContext: Context? = null
    private var pollJob: Job? = null
    private var reconnectJob: Job? = null
    private var wakeProbe: Job? = null
    @Volatile private var powerAwake = true
    @Volatile private var powerRevision = 0L
    private var callbacksRegistered = false
    private var callbackRegistrationMask = 0
    @Volatile private var metadataBinder: IBinder? = null
    @Volatile private var metadataReadAtMs = 0L
    private val bindingLock = Any()
    private val snapshotLock = Any()
    private val stateLock = Any()
    private enum class Signal { SPEED, RPM, STEERING, BATTERY, DOOR, LIGHT, HEADLIGHT, OUTSIDE_TEMP, ACC, REVERSE }
    private val pushedSignals = java.util.EnumSet.noneOf(Signal::class.java)
    private val generation = ConnectionGeneration()
    private val reconnectGate = BinderReconnectGate()
    @Volatile private var lastLoggedCanBoxInfo: String = ""
    private val sampleLogGate = ChangedOrHeartbeatGate(ICAR_LOG_HEARTBEAT_MS)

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
                        CB_DOOR_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); pushDoor(data.readInt(), data.readInt()) }
                        CB_LIGHT_CHANGED -> { data.enforceInterface(ICAR_CALLBACK_DESCRIPTOR); pushLight(data.readInt(), data.readInt()) }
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

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            CanBusDiagnosticLogger.log("ICAR_SERVICE_CONNECTED component=$name")
            synchronized(bindingLock) {
                if (!powerAwake) return
                reconnectGate.cancel()
            }
            if (!installBinder(service)) {
                publishConnection(false, "binder_link_failed")
                scheduleReconnect("setup_error")
                return
            }
            publishConnection(true, "service_connected")
            scope.launch {
                val callback = synchronized(bindingLock) {
                    carCallback.takeIf { powerAwake && binder === service }
                } ?: return@launch
                registerCarCallbacks(service, callback)
            }
            startPolling()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            CanBusDiagnosticLogger.log("ICAR_SERVICE_DISCONNECTED component=$name")
            invalidateBinder()
            publishConnection(false, "service_disconnected")
            scheduleReconnect("service_disconnected")
        }

        override fun onBindingDied(name: ComponentName) {
            CanBusDiagnosticLogger.log("ICAR_BINDING_DIED component=$name")
            invalidateBinder()
            publishConnection(false, "binding_died")
            scheduleReconnect("binding_died")
        }

        override fun onNullBinding(name: ComponentName) {
            CanBusDiagnosticLogger.log("ICAR_NULL_BINDING component=$name")
            invalidateBinder()
            publishConnection(false, "null_binding")
            scheduleReconnect("null_binding")
        }
    }

    fun start(context: Context) = synchronized(bindingLock) {
        val contextApp = context.applicationContext
        appContext = contextApp
        if (!powerAwake || bound) return@synchronized
        val intent = Intent(SERVICE_ACTION).setComponent(ComponentName(SERVICE_PACKAGE, SERVICE_CLASS))
        bound = runCatching {
            contextApp.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            CanBusDiagnosticLogger.log("ICAR_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        publishConnection(false, if (bound) "binding_requested" else "bind_failed")
        CanBusDiagnosticLogger.log("ICAR_BIND_REQUEST accepted=$bound component=$SERVICE_PACKAGE/$SERVICE_CLASS")
        if (!bound) scheduleReconnect("bind_failed")
    }

    private fun installBinder(service: IBinder): Boolean = synchronized(bindingLock) {
        if (!powerAwake) return@synchronized false
        invalidateBinderLocked()
        val currentGeneration = generation.next()
        val recipient = IBinder.DeathRecipient {
            synchronized(bindingLock) {
                if (binder !== service || !generation.consumeIfCurrent(currentGeneration)) return@DeathRecipient
                binder = null
                deathRecipient = null
                carCallback = null
                CanBusDiagnosticLogger.log("ICAR_BINDER_DIED")
                publishConnection(false, "binder_died")
                scheduleReconnect("binder_died")
            }
        }
        return@synchronized runCatching {
            service.linkToDeath(recipient, 0)
            binder = service
            deathRecipient = recipient
            carCallback = createCallback(service, currentGeneration)
            synchronized(stateLock) { _state.value = CarServiceState(lastEvent = "binder_installed") }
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
    }

    internal fun setPowerAwake(context: Context, awake: Boolean): Unit = synchronized(bindingLock) {
        if (powerAwake == awake) return@synchronized
        powerAwake = awake
        val revision = ++powerRevision
        reconnectGate.cancel()
        reconnectJob?.cancel()
        reconnectJob = null
        pollJob?.cancel()
        pollJob = null
        wakeProbe?.cancel()
        wakeProbe = null
        if (!awake) {
            metadataBinder = null
            synchronized(stateLock) { _state.value = CarServiceState(lastEvent = "power_suspended") }
            return@synchronized
        }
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
            val alive = runCatching { service.isBinderAlive && service.pingBinder() }.getOrDefault(false)
            synchronized(bindingLock) {
                if (!isCurrentWake()) return@launch
                if (alive) {
                    publishConnection(true, "power_resumed")
                    if (!callbacksRegistered) scope.launch { registerCarCallbacks(service, callback) }
                    startPolling()
                } else {
                    rebindAfterWake(context)
                }
            }
        }
    }

    private fun rebindAfterWake(context: Context) {
        if (bound) runCatching { context.applicationContext.unbindService(connection) }
        bound = false
        invalidateBinder()
        start(context)
    }

    private fun scheduleReconnect(reason: String): Unit = synchronized(bindingLock) {
        if (!powerAwake) return@synchronized
        val reconnectGeneration = reconnectGate.request() ?: return@synchronized
        CanBusDiagnosticLogger.log(
            "ICAR_RECONNECT_SCHEDULED reason=$reason delayMs=$RECONNECT_DELAY_MS"
        )
        reconnectJob = scope.launch {
            delay(RECONNECT_DELAY_MS)
            if (!reconnectGate.consume(reconnectGeneration)) return@launch
            val context = appContext ?: return@launch
            synchronized(bindingLock) {
                if (!powerAwake) return@launch
                if (bound) runCatching { context.unbindService(connection) }
                bound = false
                generation.invalidate()
                invalidateBinderLocked()
            }
            start(context)
        }
    }

    fun captureSnapshot() {
        scope.launch { readSnapshot() }
    }

    internal fun resetDiagnosticLogGate() {
        lastLoggedCanBoxInfo = ""
        sampleLogGate.reset()
    }

    private fun startPolling() {
        if (!powerAwake || pollJob?.isActive == true) return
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
                        readSnapshot()
                        sampledBinder = current
                    }
                } catch (error: Exception) {
                    CanBusDiagnosticLogger.log("ICAR_POLL_ERROR ${error.javaClass.simpleName}:${error.message}")
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun readSnapshot(): Unit = synchronized(snapshotLock) {
        val revision = powerRevision
        if (!powerAwake) return
        val currentBinder = binder ?: return
        val startedAtMs = SystemClock.elapsedRealtime()
        synchronized(stateLock) { pushedSignals.clear() }
        val readMetadata = metadataBinder !== currentBinder ||
            startedAtMs - metadataReadAtMs >= METADATA_INTERVAL_MS
        val rpm = readRealTimeInfo(currentBinder, REALTIME_RPM).toTelemetryInt()
        val speed = readRealTimeInfo(currentBinder, REALTIME_SPEED).toTelemetryInt()
        // Only the getter uses -1 for absence; a pushed -1 degree angle is valid.
        val steer = readRealTimeInfo(currentBinder, REALTIME_STEERING).takeUnless { it == -1f }.toSteeringInt()
        val doorMask = readInt(currentBinder, TRANSACTION_GET_DOOR_STATUS_MASK)
        val lightMask = readInt(currentBinder, TRANSACTION_GET_LIGHT_STATUS_MASK)
        val headLight = readBoolean(currentBinder, TRANSACTION_GET_HEAD_LIGHT_STATUS)
        val outsideTemp = readInt(currentBinder, TRANSACTION_GET_OUTSIDE_TEMP_RAW_VALUE)
        val previous = _state.value
        val carId = if (readMetadata) {
            readInt(currentBinder, TRANSACTION_GET_CAR_ID)
        } else previous.carId
        val carModelConfig = if (readMetadata) {
            readInt(currentBinder, TRANSACTION_GET_CAR_MODEL_CONFIG)
        } else previous.carModelConfig
        val powerStatus = readInt(currentBinder, TRANSACTION_GET_POWER_STATUS)
        val accOn = readBoolean(currentBinder, TRANSACTION_IS_ACC_ON)
        val fastReverse = readBoolean(currentBinder, TRANSACTION_IS_IN_FAST_REVERSE)
        val ccdStatus = readInt(currentBinder, TRANSACTION_GET_CCD_STATUS)
        val handbrakeStatus = readInt(currentBinder, TRANSACTION_GET_HANDBRAKE_STATUS)
        // getExtraState(0) = tensión de batería. El MCU la emite como raw/100 V
        // (CIS_V2.processExtraCarState); sentinel de desconocido = -1.0f. Camino MCU,
        // independiente del decode PSA sellado, así que puede venir poblada en el C4.
        val batteryVoltage = readExtraState(currentBinder, EXTRA_STATE_BATTERY_VOLTAGE)
            .toBatteryVoltage()
        val maintenanceDays = if (readMetadata) {
            readInt(currentBinder, TRANSACTION_GET_MAINTENANCE_DAYS)
        } else previous.maintenanceDays
        val maintenanceMileage = if (readMetadata) {
            readInt(currentBinder, TRANSACTION_GET_MAINTENANCE_MILEAGE)
        } else previous.maintenanceMileage
        val protocolMcuVersion = if (readMetadata) {
            readString(currentBinder, TRANSACTION_GET_PROTOCOL_MCU_VERSION).orEmpty()
        } else previous.protocolMcuVersion
        val protocolCanVersion = if (readMetadata) {
            readString(currentBinder, TRANSACTION_GET_PROTOCOL_CAN_VERSION).orEmpty()
        } else previous.protocolCanVersion
        val hardwareVersion = if (readMetadata) {
            readString(currentBinder, TRANSACTION_GET_HARDWARE_VERSION_STRING).orEmpty()
        } else previous.hardwareVersion
        val clusterVersion = if (readMetadata) {
            readString(currentBinder, TRANSACTION_GET_CLUSTER_VERSION).orEmpty()
        } else previous.clusterVersion
        val vin = if (readMetadata) {
            readString(currentBinder, TRANSACTION_GET_CAR_VIN).orEmpty()
        } else previous.vin
        if (!powerAwake || powerRevision != revision || binder !== currentBinder) return
        if (readMetadata) {
            metadataBinder = currentBinder
            metadataReadAtMs = startedAtMs
        }

        val hasData = rpm != UNKNOWN_INT ||
            speed != UNKNOWN_INT ||
            doorMask != UNKNOWN_INT ||
            lightMask != UNKNOWN_INT ||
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
        if (!hasData) return

        val sampledAtMs = startedAtMs
        val next = CarServiceState(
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
        val merged = synchronized(stateLock) {
            if (!powerAwake || powerRevision != revision || binder !== currentBinder) return
            val current = _state.value
            val keepSpeed = Signal.SPEED in pushedSignals || next.speed == UNKNOWN_INT
            val keepRpm = Signal.RPM in pushedSignals || next.rpm == UNKNOWN_INT
            val keepBattery = Signal.BATTERY in pushedSignals || !next.batteryVoltage.isFinite()
            next.copy(
                speed = if (keepSpeed) current.speed else next.speed,
                rpm = if (keepRpm) current.rpm else next.rpm,
                steeringAngle = if (Signal.STEERING in pushedSignals) current.steeringAngle else next.steeringAngle,
                batteryVoltage = if (keepBattery) current.batteryVoltage else next.batteryVoltage,
                doorMask = if (Signal.DOOR in pushedSignals) current.doorMask else next.doorMask,
                lightMask = if (Signal.LIGHT in pushedSignals) current.lightMask else next.lightMask,
                headLightOn = if (Signal.HEADLIGHT in pushedSignals) current.headLightOn else next.headLightOn,
                outsideTempRaw = if (Signal.OUTSIDE_TEMP in pushedSignals) current.outsideTempRaw else next.outsideTempRaw,
                accOn = if (Signal.ACC in pushedSignals) current.accOn else next.accOn,
                fastReverse = if (Signal.REVERSE in pushedSignals) current.fastReverse else next.fastReverse,
                lastSampleAtMs = maxOf(current.lastSampleAtMs, sampledAtMs),
                lastSpeedAtMs = if (keepSpeed) current.lastSpeedAtMs else next.lastSpeedAtMs,
                lastRpmAtMs = if (keepRpm) current.lastRpmAtMs else next.lastRpmAtMs,
                lastBatteryAtMs = if (keepBattery) current.lastBatteryAtMs else next.lastBatteryAtMs
            ).also { _state.value = it }
        }
        if (CanBusDiagnosticLogger.state.value.active) {
            logCanBoxInfoIfChanged(merged)
            val sample = JancarStatusDiagnosticData(
                powerStatus = merged.powerStatus,
                accOn = merged.accOn,
                fastReverse = merged.fastReverse,
                ccdStatus = merged.ccdStatus,
                handbrakeStatus = merged.handbrakeStatus
            ).toStatusLog()
            val raw = android.util.Log.isLoggable("BBird_CanRaw", android.util.Log.DEBUG)
            val decision = sampleLogGate.evaluate(sample, SystemClock.elapsedRealtime(), raw)
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log("PSA_STATUS source=icar_cache validation=unvalidated $sample suppressed=${decision.suppressed}")
            }
        }
    }

    private fun logCanBoxInfoIfChanged(state: CarServiceState) {
        val info = "carId=${state.carId.asLogValue()} " +
            "carModelConfig=${state.carModelConfig.asLogValue()} " +
            "powerStatus=${state.powerStatus.asLogValue()} " +
            "accOn=${state.accOn ?: "--"} " +
            "fastReverse=${state.fastReverse ?: "--"} " +
            "ccd=${state.ccdStatus.asLogValue()} " +
            "handbrake=${state.handbrakeStatus.asLogValue()} " +
            "battery=${state.batteryVoltage.asBatteryVoltageLogValue()} " +
            "maintenanceDays=${state.maintenanceDays.asLogValue()} " +
            "maintenanceMileage=${state.maintenanceMileage.asLogValue()} " +
            "protocolMcu=${state.protocolMcuVersion.ifBlank { "--" }} " +
            "protocolCan=${state.protocolCanVersion.ifBlank { "--" }} " +
            "hardware=${state.hardwareVersion.ifBlank { "--" }} " +
            "cluster=${state.clusterVersion.ifBlank { "--" }} " +
            "vinPresent=${state.vin.isNotBlank()}"
        if (info == lastLoggedCanBoxInfo) return
        lastLoggedCanBoxInfo = info
        CanBusDiagnosticLogger.log("ICAR_CANBOX_INFO $info")
    }

    private fun readRealTimeInfo(service: IBinder, id: Int): Float? {
        val reply = transact(service, TRANSACTION_GET_REAL_TIME_INFO) { data ->
            data.writeInt(id)
        } ?: return null
        return try {
            reply.readFloat()
        } finally {
            reply.recycle()
        }
    }

    private fun registerCarCallbacks(service: IBinder, callback: IBinder) {
        val revision = synchronized(bindingLock) {
            if (!powerAwake || binder !== service || carCallback !== callback || callbacksRegistered) return
            callbacksRegistered = true
            powerRevision
        }
        runCatching {
            intArrayOf(0, REALTIME_SPEED, REALTIME_RPM, REALTIME_STEERING).forEachIndexed { index, id ->
                val bit = 1 shl index
                val missing = synchronized(bindingLock) {
                    if (!powerAwake || binder !== service || carCallback !== callback) return@runCatching
                    callbackRegistrationMask and bit == 0
                }
                if (!missing) return@forEachIndexed
                val code = if (index == 0) TRANSACTION_REGISTER_CALLBACK else TRANSACTION_REGISTER_REAL_TIME_INFO
                val reply = transact(service, code) { data ->
                    if (index != 0) data.writeInt(id)
                    data.writeStrongBinder(callback)
                }
                if (reply != null) {
                    reply.recycle()
                    synchronized(bindingLock) {
                        if (binder === service && carCallback === callback) callbackRegistrationMask = callbackRegistrationMask or bit
                    }
                }
            }
            CanBusDiagnosticLogger.log("ICAR_CALLBACKS_REGISTERED")
        }.onFailure { error ->
            CanBusDiagnosticLogger.log(
                "ICAR_CALLBACK_REGISTER_ERROR ${error.javaClass.simpleName}:${error.message}"
            )
        }
        val resume = synchronized(bindingLock) {
            if (binder !== service || carCallback !== callback) false else {
                callbacksRegistered = callbackRegistrationMask == 0b1111
                powerAwake && powerRevision != revision && !callbacksRegistered
            }
        }
        if (resume) scope.launch { registerCarCallbacks(service, callback) }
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

    // El mapa de puertas está completamente verificado (los 5 bits físicos, ver
    // citroen_c4_canbus_signal_inventory.md), así que ya no se registra el evento
    // en el .txt: no aportaría conocimiento nuevo. El doorMask se sigue publicando
    // en el estado para el comportamiento del launcher. changeMask se mantiene por
    // la firma del callback aunque ya no se use.
    private fun pushDoor(changeMask: Int, statusMask: Int) {
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.DOOR) { it.copy(connected = true, doorMask = statusMask, lastSampleAtMs = now, lastEvent = "push_door") }
    }

    private fun pushLight(changeMask: Int, statusMask: Int) {
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.LIGHT) { it.copy(connected = true, lightMask = statusMask, lastSampleAtMs = now, lastEvent = "push_light") }
    }

    private fun pushHeadLight(on: Boolean) {
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.HEADLIGHT) { it.copy(connected = true, headLightOn = on, lastSampleAtMs = now, lastEvent = "push_headlight") }
    }

    private fun pushOutsideTemp(raw: Int) {
        val now = SystemClock.elapsedRealtime()
        updateSignal(Signal.OUTSIDE_TEMP) { it.copy(connected = true, outsideTempRaw = raw, lastSampleAtMs = now, lastEvent = "push_outtemp") }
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

    private fun readExtraState(service: IBinder, id: Int): Float? {
        val reply = transact(service, TRANSACTION_GET_EXTRA_STATE) { data ->
            data.writeInt(id)
        } ?: return null
        return try {
            reply.readFloat()
        } finally {
            reply.recycle()
        }
    }

    private fun readInt(service: IBinder, code: Int): Int {
        val reply = transact(service, code) ?: return UNKNOWN_INT
        return try {
            reply.readInt()
        } finally {
            reply.recycle()
        }
    }

    private fun readBoolean(service: IBinder, code: Int): Boolean? {
        val reply = transact(service, code) ?: return null
        return try {
            reply.readInt() != 0
        } finally {
            reply.recycle()
        }
    }

    private fun readString(service: IBinder, code: Int): String? {
        val reply = transact(service, code) ?: return null
        return try {
            reply.readString()
        } finally {
            reply.recycle()
        }
    }

    private fun transact(
        service: IBinder,
        code: Int,
        writeData: ((Parcel) -> Unit)? = null
    ): Parcel? {
        if (!powerAwake) return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(CAR_DESCRIPTOR)
            writeData?.invoke(data)
            if (!service.transact(code, data, reply, 0)) {
                reply.recycle()
                null
            } else {
                reply.readException()
                reply
            }
        } catch (error: Exception) {
            reply.recycle()
            CanBusDiagnosticLogger.log("ICAR_READ_ERROR code=$code ${error.javaClass.simpleName}:${error.message}")
            null
        } finally {
            data.recycle()
        }
    }

    private fun publishConnection(connected: Boolean, event: String) = synchronized(stateLock) {
        if (connected && !powerAwake) return@synchronized
        _state.update { it.copy(
            connected = connected,
            lastEvent = event
        ) }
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

    private fun Int.asLogValue(): String =
        if (this == UNKNOWN_INT) "--" else toString()

    private const val SERVICE_PACKAGE = "com.jancar.services"
    private const val ICAR_LOG_HEARTBEAT_MS = 30_000L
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
    private const val RECONNECT_DELAY_MS = 1_000L
    private const val UNKNOWN_INT = Int.MIN_VALUE
    private val UNKNOWN_FLOAT = Float.NaN
}

package com.ruben.launcherruby.hardware.canbus.client

import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger

import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.policy.ConnectionGeneration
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Cliente pasivo para la vía "CanBusExternManager" del servicio CAN OEM
 * (com.can.ui.CanPopWind), la misma que usa el HOME chino.
 *
 * A diferencia de [JancarCanBusClient] (que habla ICanBus y decodifica parcels
 * crudos), esta vía entrega datos YA formateados por push: ángulo de dirección
 * normalizado a ±780, puertas como booleanos, radar en 4 zonas + max por lado,
 * y marcha atrás/ACC. Solo registra un callback; no envía nada al vehículo.
 *
 * Se expone como StateFlow para alimentar un futuro overlay de marcha atrás/radar.
 * Wire format verificado en ICanbusCallback.java / ICanbusService.java de los exports.
 */
object JancarExternCanClient {

    data class ExternCanState(
        val connected: Boolean = false,
        val reverseGear: Boolean? = null,
        val steeringAngle: Int = UNKNOWN_INT,
        val acc: Boolean? = null,
        val frontLeftDoor: Boolean? = null,
        val frontRightDoor: Boolean? = null,
        val rearLeftDoor: Boolean? = null,
        val rearRightDoor: Boolean? = null,
        val bonnet: Boolean? = null,
        val trunk: Boolean? = null,
        val frontRadarNearest: Int = UNKNOWN_INT,
        val rearRadarNearest: Int = UNKNOWN_INT,
        val lastEvent: String = "idle",
        val lastSampleAtMs: Long = 0L
    )

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.externCanIpc)
    private val wakeDispatcher = DispatcherProvider.io
    private val _state = MutableStateFlow(ExternCanState())
    val state: StateFlow<ExternCanState> = _state.asStateFlow()

    @Volatile private var bound = false
    @Volatile private var externBinder: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null
    private var appContext: Context? = null
    @Volatile private var powerAwake = true
    @Volatile private var powerRevision = 0L
    private var wakeProbe: Job? = null
    private var callbackRegistered = false
    private val logGate = ChangedOrHeartbeatGate(EXTERN_LOG_HEARTBEAT_MS)
    private val bindingLock = Any()
    private val generation = ConnectionGeneration()
    private val reconnect = ServiceReconnectController.onMainThread {
        synchronized(bindingLock) { if (!callbackRegistered) rebind() }
    }

    // ICanbusCallback.Stub que implementamos: CanbusExternServiceTools transacta contra
    // este Binder. Códigos y orden de lectura verificados en ICanbusCallback.java.
    private fun createCallback(callbackGeneration: Long) = object : Binder() {
        init { attachInterface(null, EXTERN_CALLBACK_DESCRIPTOR) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(EXTERN_CALLBACK_DESCRIPTOR)
                return true
            }
            return runCatching {
                var handled = true
                var writeReply = true
                synchronized(bindingLock) {
                    if (!powerAwake || !generation.isCurrent(callbackGeneration) || externBinder == null) {
                        reply?.writeNoException()
                        return@runCatching true
                    }
                    when (code) {
                        CB_ON_REVERSE -> { data.enforceInterface(EXTERN_CALLBACK_DESCRIPTOR); onReverse(data.readInt()) }
                        CB_ON_LR_REVERSE -> { data.enforceInterface(EXTERN_CALLBACK_DESCRIPTOR); data.readInt() }
                        CB_ON_RRADAR -> { data.enforceInterface(EXTERN_CALLBACK_DESCRIPTOR); onRearRadar(data.readInt(), data.readInt(), data.readInt(), data.readInt()) }
                        CB_ON_FRADAR -> { data.enforceInterface(EXTERN_CALLBACK_DESCRIPTOR); onFrontRadar(data.readInt(), data.readInt(), data.readInt(), data.readInt()) }
                        CB_ON_ANGLE -> { data.enforceInterface(EXTERN_CALLBACK_DESCRIPTOR); onAngle(data.readInt()) }
                        CB_ON_DOOR -> { data.enforceInterface(EXTERN_CALLBACK_DESCRIPTOR); onDoor(data.readInt() != 0, data.readInt() != 0, data.readInt() != 0, data.readInt() != 0, data.readInt() != 0, data.readInt() != 0) }
                        CB_ON_ACC -> { data.enforceInterface(EXTERN_CALLBACK_DESCRIPTOR); onAcc(data.readInt() != 0) }
                        CB_ON_HVAC_INFO -> {
                            // El servicio escribe left,right,ac[,fan,outsideTemp] (nº de args
                            // varía por versión de AIDL). Leemos los 3 estables y descartamos el
                            // resto: BlackBird ya decodifica HVAC por la vía ICanBus.
                            data.enforceInterface(EXTERN_CALLBACK_DESCRIPTOR)
                            data.readString(); data.readString(); data.readInt()
                        }
                        else -> {
                            writeReply = false
                            handled = super.onTransact(code, data, reply, flags)
                        }
                    }
                }
                if (writeReply) reply?.writeNoException()
                handled
            }.getOrElse { error ->
                CanBusDiagnosticLogger.log("EXTERN_CALLBACK_ERROR code=$code ${error.javaClass.simpleName}:${error.message}")
                reply?.writeNoException()
                true
            }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            CanBusDiagnosticLogger.log("EXTERN_SERVICE_CONNECTED component=$name")
            val setupGeneration = synchronized(bindingLock) {
                if (!powerAwake) return
                reconnect.cancelPending()
                unlinkBinderLocked()
                generation.next()
            }
            scope.launch {
                runCatching {
                    if (!generation.isCurrent(setupGeneration)) return@runCatching
                    val extern = getCanService(service) ?: error("getCanService(CanBusExternManager) returned null")
                    check(installBinder(extern, setupGeneration)) { "linkToDeath failed" }
                    check(registerCallback(extern, setupGeneration)) { "registerCallback failed" }
                    synchronized(bindingLock) {
                        if (generation.isCurrent(setupGeneration)) {
                            callbackRegistered = true
                            reconnect.connected()
                            if (powerAwake) _state.update { it.copy(connected = true, lastEvent = "service_connected") }
                        }
                    }
                }.onFailure { error ->
                    CanBusDiagnosticLogger.log("EXTERN_SETUP_ERROR ${error.javaClass.simpleName}:${error.message}")
                    synchronized(bindingLock) {
                        if (generation.isCurrent(setupGeneration)) disconnect("setup_error")
                    }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            CanBusDiagnosticLogger.log("EXTERN_SERVICE_DISCONNECTED component=$name")
            disconnect("service_disconnected")
        }

        override fun onBindingDied(name: ComponentName) {
            CanBusDiagnosticLogger.log("EXTERN_BINDING_DIED component=$name")
            releaseDeadBinding("binding_died")
        }

        override fun onNullBinding(name: ComponentName) {
            CanBusDiagnosticLogger.log("EXTERN_NULL_BINDING component=$name")
            releaseDeadBinding("null_binding")
        }

        private fun releaseDeadBinding(event: String): Unit = synchronized(bindingLock) {
            if (bound) {
                runCatching { appContext?.unbindService(this) }
                bound = false
            }
            disconnect(event)
        }
    }

    fun start(context: Context) = synchronized(bindingLock) {
        val contextApp = context.applicationContext
        appContext = contextApp
        if (!powerAwake || bound) return@synchronized
        val intent = Intent().setComponent(ComponentName(CAN_PACKAGE, CAN_SERVICE_CLASS))
        bound = runCatching {
            contextApp.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            CanBusDiagnosticLogger.log("EXTERN_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        CanBusDiagnosticLogger.log("EXTERN_BIND_REQUEST accepted=$bound")
        if (!bound) reconnect.schedule()
    }

    internal fun setPowerAwake(awake: Boolean): Unit = synchronized(bindingLock) {
        if (powerAwake == awake) return@synchronized
        powerAwake = awake
        val revision = ++powerRevision
        wakeProbe?.cancel()
        wakeProbe = null
        reconnect.setEnabled(awake)
        if (!awake) {
            if (externBinder == null) generation.invalidate()
            _state.value = ExternCanState(lastEvent = "power_suspended")
            return@synchronized
        }
        reconnect.connected()
        val service = externBinder
        if (service == null || !callbackRegistered) {
            rebind()
            return@synchronized
        }
        fun isCurrentWake() = powerAwake && powerRevision == revision && externBinder === service && callbackRegistered
        wakeProbe = scope.launch(wakeDispatcher) {
            if (!synchronized(bindingLock) { isCurrentWake() }) return@launch
            val alive = service.pingBinderBounded()
            synchronized(bindingLock) {
                if (!isCurrentWake()) return@launch
                if (!alive) rebind()
                else _state.update { current ->
                    if (!current.connected) current.copy(connected = true, lastEvent = "power_resumed") else current
                }
            }
        }
    }

    internal fun retryIfExhausted() = reconnect.retryIfExhausted()

    private fun installBinder(binder: IBinder, setupGeneration: Long): Boolean {
        val recipient = IBinder.DeathRecipient {
            synchronized(bindingLock) {
                if (externBinder !== binder || !generation.consumeIfCurrent(setupGeneration)) return@DeathRecipient
                externBinder = null
                deathRecipient = null
                callbackRegistered = false
                CanBusDiagnosticLogger.log("EXTERN_BINDER_DIED")
                _state.value = ExternCanState(connected = false, lastEvent = "binder_died")
                reconnect.schedule()
            }
        }
        synchronized(bindingLock) {
            if (!powerAwake || !generation.isCurrent(setupGeneration)) return false
            unlinkBinderLocked()
            externBinder = binder
            deathRecipient = recipient
        }
        val linked = runCatching { binder.linkToDeath(recipient, 0) }.isSuccess
        return synchronized(bindingLock) {
            if (!generation.isCurrent(setupGeneration)) {
                if (linked) runCatching { binder.unlinkToDeath(recipient, 0) }
                false
            } else {
                if (!linked) {
                    externBinder = null
                    deathRecipient = null
                }
                linked
            }
        }
    }

    private fun disconnect(event: String) = synchronized(bindingLock) {
        invalidateBinder()
        _state.value = ExternCanState(connected = false, lastEvent = event)
        reconnect.schedule()
    }

    private fun invalidateBinder() = synchronized(bindingLock) {
        generation.invalidate()
        unlinkBinderLocked()
    }

    private fun unlinkBinderLocked() {
        val current = externBinder
        val recipient = deathRecipient
        if (current != null && recipient != null) {
            runCatching { current.unlinkToDeath(recipient, 0) }
        }
        externBinder = null
        deathRecipient = null
        callbackRegistered = false
    }

    private fun rebind(): Unit = synchronized(bindingLock) {
        if (!powerAwake) return@synchronized
        val context = appContext ?: return@synchronized
        if (bound) runCatching { context.unbindService(connection) }
        bound = false
        invalidateBinder()
        start(context)
    }

    private fun getCanService(uiBinder: IBinder): IBinder? = uiBinder.transactParcel(
        descriptor = CAN_UI_DESCRIPTOR,
        code = TRANSACTION_GET_CAN_SERVICE,
        onError = { error -> CanBusDiagnosticLogger.log("EXTERN_TRANSACT_ERROR code=$TRANSACTION_GET_CAN_SERVICE ${error.javaClass.simpleName}:${error.message}") },
        write = { it.writeString(SERVICE_EXTERN_NAME) },
        read = { it.readStrongBinder() }
    )

    private fun registerCallback(binder: IBinder, token: Long): Boolean {
        synchronized(bindingLock) {
            if (!powerAwake || !generation.isCurrent(token)) return false
        }
        val callback = createCallback(token)
        val ok = binder.transactParcel(
            descriptor = EXTERN_SERVICE_DESCRIPTOR,
            code = TRANSACTION_REGISTER_CALLBACK,
            onDeadObject = { synchronized(bindingLock) { if (externBinder === binder) disconnect("dead_object") } },
            onError = { error -> CanBusDiagnosticLogger.log("EXTERN_TRANSACT_ERROR code=$TRANSACTION_REGISTER_CALLBACK ${error.javaClass.simpleName}:${error.message}") },
            write = { it.writeStrongBinder(callback) },
            read = { Unit }
        ) != null
        if (!ok) return false
        CanBusDiagnosticLogger.log("EXTERN_CALLBACK_REGISTERED")
        return true
    }

    private fun onReverse(value: Int) {
        _state.update { it.copy(connected = true, reverseGear = value != 0, lastSampleAtMs = SystemClock.elapsedRealtime(), lastEvent = "reverse") }
        logStateIfChanged()
    }

    private fun onAngle(value: Int) {
        _state.update { it.copy(connected = true, steeringAngle = value, lastSampleAtMs = SystemClock.elapsedRealtime(), lastEvent = "angle") }
    }

    private fun onAcc(on: Boolean) {
        _state.update { it.copy(connected = true, acc = on, lastSampleAtMs = SystemClock.elapsedRealtime(), lastEvent = "acc") }
        logStateIfChanged()
    }

    private fun onDoor(fl: Boolean, fr: Boolean, rl: Boolean, rr: Boolean, bonnet: Boolean, trunk: Boolean) {
        _state.update {
            it.copy(
                connected = true,
                frontLeftDoor = fl, frontRightDoor = fr,
                rearLeftDoor = rl, rearRightDoor = rr,
                bonnet = bonnet, trunk = trunk,
                lastSampleAtMs = SystemClock.elapsedRealtime(), lastEvent = "door"
            )
        }
        logStateIfChanged()
    }

    private fun onFrontRadar(z0: Int, z1: Int, z2: Int, z3: Int) {
        _state.update { it.copy(connected = true, frontRadarNearest = nearestObstacle(z0, z1, z2, z3), lastSampleAtMs = SystemClock.elapsedRealtime(), lastEvent = "fradar") }
        logStateIfChanged()
    }

    private fun onRearRadar(z0: Int, z1: Int, z2: Int, z3: Int) {
        _state.update { it.copy(connected = true, rearRadarNearest = nearestObstacle(z0, z1, z2, z3), lastSampleAtMs = SystemClock.elapsedRealtime(), lastEvent = "rradar") }
        logStateIfChanged()
    }

    // Zonas 0..4 = nivel de obstáculo (0 = más cerca); 5 = sin obstáculo/fuera de rango.
    internal fun nearestObstacle(z0: Int, z1: Int, z2: Int, z3: Int): Int {
        val nearest = minOf(minOf(z0.validRadarZone(), z1.validRadarZone()), minOf(z2.validRadarZone(), z3.validRadarZone()))
        return if (nearest == 5) UNKNOWN_INT else nearest
    }

    private fun Int.validRadarZone(): Int = if (this in 0..4) this else 5

    private fun logStateIfChanged() {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val s = _state.value
        val line = "reverse=${s.reverseGear ?: "--"} acc=${s.acc ?: "--"} " +
            "angle=${s.steeringAngle.orDash()} fRadar=${s.frontRadarNearest.orDash()} " +
            "rRadar=${s.rearRadarNearest.orDash()} doors=${doorSummary(s)}"
        val raw = android.util.Log.isLoggable("BBird_CanRaw", android.util.Log.DEBUG)
        val decision = logGate.evaluate(line, SystemClock.elapsedRealtime(), raw)
        if (decision.shouldLog) {
            CanBusDiagnosticLogger.log("EXTERN_STATE $line suppressed=${decision.suppressed}")
        }
    }

    private fun doorSummary(s: ExternCanState): String =
        listOfNotNull(
            "fl".takeIf { s.frontLeftDoor == true },
            "fr".takeIf { s.frontRightDoor == true },
            "rl".takeIf { s.rearLeftDoor == true },
            "rr".takeIf { s.rearRightDoor == true },
            "bonnet".takeIf { s.bonnet == true },
            "trunk".takeIf { s.trunk == true }
        ).joinToString("+").ifEmpty { "closed" }

    private fun Int.orDash(): String = if (this == UNKNOWN_INT) "--" else toString()

    private const val CAN_PACKAGE = "com.can.activity"
    private const val CAN_SERVICE_CLASS = "com.can.ui.CanPopWind"
    private const val CAN_UI_DESCRIPTOR = "com.autoai.canbus.ICanUI"
    private const val EXTERN_SERVICE_DESCRIPTOR = "com.jancar.canbus.ICanbusService"
    private const val EXTERN_CALLBACK_DESCRIPTOR = "com.jancar.canbus.ICanbusCallback"
    private const val SERVICE_EXTERN_NAME = "CanBusExternManager"
    private const val INTERFACE_TRANSACTION = 1598968902

    private const val TRANSACTION_GET_CAN_SERVICE = 1
    private const val TRANSACTION_REGISTER_CALLBACK = 1

    private const val CB_ON_REVERSE = 1
    private const val CB_ON_LR_REVERSE = 2
    private const val CB_ON_RRADAR = 3
    private const val CB_ON_FRADAR = 4
    private const val CB_ON_ANGLE = 5
    private const val CB_ON_DOOR = 6
    private const val CB_ON_ACC = 7
    private const val CB_ON_HVAC_INFO = 8

    private const val EXTERN_LOG_HEARTBEAT_MS = 30_000L
    private const val UNKNOWN_INT = Int.MIN_VALUE
}

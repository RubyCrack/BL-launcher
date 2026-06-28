package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.core.diagnostics.ChangedOrHeartbeatGate
import com.ruben.launcherruby.core.events.DispatcherProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cliente de diagnóstico pasivo para el servicio CAN Jancar.
 *
 * Usa transacciones Binder de solo lectura verificadas en la APK original.
 * No contiene ninguna llamada de escritura hacia el vehículo.
 */
object JancarCanBusClient {

    data class CallbackDiagnostics(
        val counts: Map<String, Int> = emptyMap()
    ) {
        fun toDiagnosticLines(): List<String> =
            if (counts.isEmpty()) {
                listOf("none=0")
            } else {
                counts.toSortedMap().map { (name, count) -> "$name=$count" }
            }
    }

    data class NativeCanState(
        val connected: Boolean = false,
        val rpm: Int = UNKNOWN_INT,
        val speed: Int = UNKNOWN_INT,
        val gear: Int = UNKNOWN_INT,
        val rangeKm: Int = UNKNOWN_INT,
        val coolantTemp: Int = UNKNOWN_INT,
        val ambientTemp: Int = UNKNOWN_INT,
        val leftTurn: Int = UNKNOWN_INT,
        val rightTurn: Int = UNKNOWN_INT,
        val hazard: Int = UNKNOWN_INT,
        val cabin: CabinSnapshot = CabinSnapshot(),
        val lastDashboardAtMs: Long = 0L,
        val lastLightAtMs: Long = 0L,
        val lastCabinAtMs: Long = 0L,
        val lastEvent: String = "idle"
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

        fun changesFrom(previous: CabinSnapshot): String {
            if (!previous.hasKnownOpening()) return "initial"
            return aperturas().zip(previous.aperturas())
                .filter { (current, old) ->
                    current.third != UNKNOWN_INT && old.third != UNKNOWN_INT && current.third != old.third
                }
                .joinToString("+") { (current, old) ->
                    "${current.first}:${old.third}->${current.third}"
                }
                .ifBlank { "none" }
        }

        fun toLogString(): String =
            "bonnet=${bonnet.asLogValue()} flDoor=${frontLeftDoor.asLogValue()} " +
                "frDoor=${frontRightDoor.asLogValue()} rlDoor=${rearLeftDoor.asLogValue()} " +
                "rrDoor=${rearRightDoor.asLogValue()} trunk=${trunk.asLogValue()} " +
                "electricTrunk=${electricTrunk.asLogValue()} " +
                "electricTrunkDirection=${electricTrunkDirection.asLogValue()} " +
                "leftBelt=${leftSafetyBelt.asLogValue()} rightBelt=${rightSafetyBelt.asLogValue()} " +
                "sunroof=${sunroof.asLogValue()} sunshade=${sunroofSunshade.asLogValue()} " +
                "flWindow=${frontLeftWindow.asLogValue()} frWindow=${frontRightWindow.asLogValue()} " +
                "rlWindow=${rearLeftWindow.asLogValue()} rrWindow=${rearRightWindow.asLogValue()} " +
                "lock=${lockStatus.asLogValue()}"
    }

    // Scope process-scoped, diseñado para vivir con la aplicación y manejar reconexiones.
    // Solo lanza coroutines de corta duración (captureSnapshot), por lo que no hay riesgo de leak.
    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.io)
    private val _state = MutableStateFlow(NativeCanState())
    val state: StateFlow<NativeCanState> = _state.asStateFlow()
    private val callbackCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val dashboardLogGate = ChangedOrHeartbeatGate(DASHBOARD_HEARTBEAT_MS)
    private val cabinLogGate = ChangedOrHeartbeatGate(DEFAULT_CALLBACK_HEARTBEAT_MS)
    private val steerLogGate = ChangedOrHeartbeatGate(DEFAULT_CALLBACK_HEARTBEAT_MS)
    private val lightLogGate = ChangedOrHeartbeatGate(DEFAULT_CALLBACK_HEARTBEAT_MS)
    private val radarLogGate = ChangedOrHeartbeatGate(DEFAULT_CALLBACK_HEARTBEAT_MS)
    private val unsupportedLogGates = ConcurrentHashMap<String, ChangedOrHeartbeatGate>()
    private var appContext: Context? = null
    @Volatile
    private var canBusBinder: IBinder? = null
    @Volatile
    private var bound = false

    private val listener = object : Binder() {
        init {
            attachInterface(null, CAN_LISTENER_DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(CAN_LISTENER_DESCRIPTOR)
                return true
            }

            return runCatching {
                data.enforceInterface(CAN_LISTENER_DESCRIPTOR)
                when (code) {
                    CALLBACK_HVAC -> logUnsupportedCallback("HVAC", data)
                    CALLBACK_CABIN -> logParcelable("CABIN", data, ::readCabin)
                    CALLBACK_RADAR -> logParcelable("RADAR", data, ::readRadar)
                    CALLBACK_STEER -> logParcelable("STEER", data, ::readSteer)
                    CALLBACK_LIGHT -> logParcelable("LIGHT", data, ::readLight)
                    CALLBACK_DASHBOARD -> logParcelable("DASHBOARD", data, ::readDashboard)
                    CALLBACK_TPMS -> logUnsupportedCallback("TPMS", data)
                    CALLBACK_DTC -> logUnsupportedCallback("DTC", data)
                    CALLBACK_BACK_VIEW -> logUnsupportedCallback("BACK_VIEW", data)
                    CALLBACK_RIGHT_VIEW -> logUnsupportedCallback("RIGHT_VIEW", data)
                    CALLBACK_PANORAMIC -> logUnsupportedCallback("PANORAMIC", data)
                    CALLBACK_PARKING_ASSIST -> logUnsupportedCallback("PARKING_ASSIST", data)
                    CALLBACK_AUDIO -> logUnsupportedCallback("AUDIO", data)
                    CALLBACK_PROPERTY_LIST -> logUnsupportedCallback("PROPERTY_LIST", data)
                    CALLBACK_DIAGNOSE -> logUnsupportedCallback("DIAGNOSE", data)
                    CALLBACK_ALARM -> logUnsupportedCallback("ALARM", data)
                    CALLBACK_CAR_PROPERTIES -> logUnsupportedCallback("CAR_PROPERTIES", data)
                    else -> return@runCatching super.onTransact(code, data, reply, flags)
                }
                reply?.writeNoException()
                true
            }.getOrElse { error ->
                CanBusDiagnosticLogger.log("CALLBACK_ERROR code=$code error=${error.javaClass.simpleName}:${error.message}")
                reply?.writeNoException()
                true
            }
        }
    }

    private val deathRecipient = IBinder.DeathRecipient {
        CanBusDiagnosticLogger.log("BINDER_DIED")
        canBusBinder = null
        publishConnection(connected = false, event = "binder_died")
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            CanBusDiagnosticLogger.log("SERVICE_CONNECTED component=$name")
            publishConnection(connected = true, event = "service_connected")
            scope.launch {
                runCatching {
                    val binder = getCanService(service)
                        ?: error("getCanService returned null")
                    canBusBinder = binder
                    binder.linkToDeath(deathRecipient, 0)
                    registerListener(binder)
                    readInitialState(binder)
                }.onFailure { error ->
                    CanBusDiagnosticLogger.log("SERVICE_SETUP_ERROR ${error.javaClass.simpleName}:${error.message}")
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            CanBusDiagnosticLogger.log("SERVICE_DISCONNECTED component=$name")
            canBusBinder = null
            publishConnection(connected = false, event = "service_disconnected")
        }

        override fun onBindingDied(name: ComponentName) {
            CanBusDiagnosticLogger.log("BINDING_DIED component=$name")
            canBusBinder = null
            publishConnection(connected = false, event = "binding_died")
            appContext?.let { context ->
                runCatching { context.unbindService(this) }
            }
            bound = false
            appContext?.let { start(it) }
        }

        override fun onNullBinding(name: ComponentName) {
            CanBusDiagnosticLogger.log("NULL_BINDING component=$name")
            publishConnection(connected = false, event = "null_binding")
            appContext?.let { context ->
                runCatching { context.unbindService(this) }
            }
            bound = false
        }
    }

    fun start(context: Context) {
        if (bound) return
        val contextApp = context.applicationContext
        appContext = contextApp
        val intent = Intent().setComponent(ComponentName(CAN_PACKAGE, CAN_SERVICE_CLASS))
        bound = runCatching {
            contextApp.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.onFailure { error ->
            CanBusDiagnosticLogger.log("BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        CanBusDiagnosticLogger.log("BIND_REQUEST accepted=$bound component=$CAN_PACKAGE/$CAN_SERVICE_CLASS")
        publishConnection(connected = false, event = if (bound) "binding_requested" else "bind_failed")
    }

    fun captureSnapshot() {
        scope.launch {
            val binder = canBusBinder
            if (binder == null) {
                CanBusDiagnosticLogger.log("SNAPSHOT_SKIPPED reason=not_connected")
                return@launch
            }
            CanBusDiagnosticLogger.log("SNAPSHOT_REQUEST")
            readInitialState(binder)
        }
    }

    internal fun resetDiagnosticLogGates() {
        callbackCounts.clear()
        dashboardLogGate.reset()
        cabinLogGate.reset()
        steerLogGate.reset()
        lightLogGate.reset()
        radarLogGate.reset()
        unsupportedLogGates.clear()
    }

    fun requestPassiveRecovery(reason: String, attempt: Int) {
        scope.launch {
            val currentBinder = canBusBinder
            if (currentBinder == null) {
                CanBusDiagnosticLogger.log(
                    "CAN_HEALTH_RECOVERY_SKIPPED attempt=$attempt reason=$reason state=not_connected"
                )
                return@launch
            }
            CanBusDiagnosticLogger.log(
                "CAN_HEALTH_RECOVERY attempt=$attempt reason=$reason action=reregister_and_snapshot"
            )
            runCatching {
                registerListener(currentBinder)
                readInitialState(currentBinder)
            }.onFailure { error ->
                CanBusDiagnosticLogger.log(
                    "CAN_HEALTH_RECOVERY_ERROR attempt=$attempt " +
                        "error=${error.javaClass.simpleName}:${error.message}"
                )
            }
        }
    }

    fun callbackDiagnostics(): CallbackDiagnostics =
        CallbackDiagnostics(callbackCounts.mapValues { (_, count) -> count.get() })

    private fun getCanService(uiBinder: IBinder): IBinder? {
        val reply = transact(uiBinder, CAN_UI_DESCRIPTOR, TRANSACTION_GET_CAN_SERVICE) { data ->
            data.writeString("CanBusManager")
        } ?: return null
        return try {
            reply.readStrongBinder()
        } finally {
            reply.recycle()
        }
    }

    private fun registerListener(binder: IBinder) {
        val reply = transact(binder, CAN_BUS_DESCRIPTOR, TRANSACTION_REGISTER_LISTENER) { data ->
            data.writeStrongBinder(listener)
        }
        reply?.recycle()
        CanBusDiagnosticLogger.log("LISTENER_REGISTERED")
    }

    private fun readInitialState(binder: IBinder) {
        readGetter(binder, "CABIN", TRANSACTION_GET_CABIN, ::readCabin)
        readGetter(binder, "RADAR", TRANSACTION_GET_RADAR, ::readRadar)
        readGetter(binder, "STEER", TRANSACTION_GET_STEER, ::readSteer)
        readGetter(binder, "LIGHT", TRANSACTION_GET_LIGHT, ::readLight)
        readGetter(binder, "DASHBOARD", TRANSACTION_GET_DASHBOARD, ::readDashboard)
    }

    private fun readGetter(
        binder: IBinder,
        name: String,
        code: Int,
        reader: (Parcel) -> Unit
    ) {
        runCatching {
            val reply = transact(binder, CAN_BUS_DESCRIPTOR, code) ?: return@runCatching
            try {
                val present = reply.readInt()
                if (present != 0) {
                    reader(reply)
                } else {
                    if (CanBusDiagnosticLogger.isAcceptingEvents) {
                        CanBusDiagnosticLogger.log("INITIAL_$name null")
                    }
                }
            } finally {
                reply.recycle()
            }
        }.onFailure { error ->
            CanBusDiagnosticLogger.log("INITIAL_${name}_ERROR ${error.javaClass.simpleName}:${error.message}")
        }
    }

    private fun transact(
        binder: IBinder,
        descriptor: String,
        code: Int,
        writeData: ((Parcel) -> Unit)? = null
    ): Parcel? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            writeData?.invoke(data)
            if (!binder.transact(code, data, reply, 0)) {
                reply.recycle()
                null
            } else {
                reply.readException()
                reply
            }
        } catch (t: Throwable) {
            // En ruta de excepción (binder muerto, RemoteException, readException()) el
            // reply NUNCA llega al caller, así que el caller no puede reciclarlo. Sin esto
            // se fuga un Parcel del pool por cada transacción fallida → reciclar aquí.
            reply.recycle()
            throw t
        } finally {
            data.recycle()
        }
    }

    private fun logParcelable(name: String, data: Parcel, reader: (Parcel) -> Unit) {
        countCallback(name)
        val present = data.readInt()
        if (present != 0) {
            reader(data)
        } else {
            if (CanBusDiagnosticLogger.isAcceptingEvents) {
                CanBusDiagnosticLogger.log("CALLBACK_$name null")
            }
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

    private fun countCallback(name: String) {
        callbackCounts.getOrPut(name) { AtomicInteger(0) }.incrementAndGet()
    }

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

    private fun readDashboard(parcel: Parcel) {
        val gear = parcel.readInt()
        val odo = parcel.readInt()
        val range = parcel.readInt()
        val rpm = parcel.readInt()
        val speed = parcel.readInt()
        val runningTime = parcel.readInt()
        val fuelTankage = parcel.readInt()

        val fuel = parcel.readFloat()
        val fuelPct = parcel.readFloat()
        val avgFuel = parcel.readFloat()
        val instFuel = parcel.readFloat()
        val coolant = parcel.readFloat()
        val oil = parcel.readFloat()
        val inlet = parcel.readFloat()
        val ambient = parcel.readFloat()

        val accPedal = parcel.readInt()
        val brakePedal = parcel.readInt()
        val throttle = parcel.readInt()

        val now = SystemClock.elapsedRealtime()
        _state.update { it.copy(
            connected = true,
            gear = gear,
            rangeKm = if (range >= 0) range else UNKNOWN_INT,
            rpm = if (rpm >= 0) rpm else UNKNOWN_INT,
            speed = if (speed >= 0) speed else UNKNOWN_INT,
            coolantTemp = coolant.toTelemetryInt(),
            ambientTemp = ambient.toExteriorTemperatureInt(),
            lastDashboardAtMs = now,
            lastEvent = "dashboard"
        ) }

        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val logStr = "gear=$gear odo=$odo range=$range rpm=$rpm speed=$speed " +
                "runningTime=$runningTime fuelTankage=$fuelTankage fuel=$fuel fuelPct=$fuelPct " +
                "avgFuel=$avgFuel instFuel=$instFuel coolant=$coolant oil=$oil " +
                "inlet=$inlet ambient=$ambient accPedal=$accPedal brakePedal=$brakePedal throttle=$throttle"
            val signature = "$gear|$range|$rpm|$speed|${coolant.toInt()}|${ambient.toInt()}"
            val decision = dashboardLogGate.evaluate(signature, now, rawCanLoggingEnabled())
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "CALLBACK_DASHBOARD $logStr suppressed=${decision.suppressed}"
                )
            }
        }
    }

    private fun readCabin(parcel: Parcel) {
        val cabin = readCabinSnapshot(parcel)
        val previousCabin = _state.value.cabin
        _state.update { it.copy(
            connected = true,
            cabin = cabin,
            lastCabinAtMs = SystemClock.elapsedRealtime(),
            lastEvent = "cabin"
        ) }
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val diagnostic = "${cabin.toLogString()} open=${cabin.openParts()} " +
                "simpleDoorMask=${cabin.simpleDoorMask().asLogValue()}"
            val decision = cabinLogGate.evaluate(
                diagnostic,
                SystemClock.elapsedRealtime(),
                rawCanLoggingEnabled()
            )
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "CALLBACK_CABIN $diagnostic changes=${cabin.changesFrom(previousCabin)} " +
                        "suppressed=${decision.suppressed}"
                )
            }
        }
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
        _state.update { it.copy(
            connected = connected,
            lastEvent = event
        ) }
    }

    private fun IntArray.getOrUnknown(index: Int): Int =
        getOrNull(index) ?: UNKNOWN_INT

    private fun FloatArray.getOrUnknown(index: Int): Float =
        getOrNull(index) ?: UNKNOWN_FLOAT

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
        val eps = parcel.readInt()
        val omega = parcel.readInt()
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val diagnostic = "eps=$eps omega=$omega"
            val decision = steerLogGate.evaluate(
                diagnostic,
                SystemClock.elapsedRealtime(),
                rawCanLoggingEnabled()
            )
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "CALLBACK_STEER $diagnostic suppressed=${decision.suppressed}"
                )
            }
        }
    }

    private fun readLight(parcel: Parcel) {
        val left = parcel.readInt()
        val right = parcel.readInt()
        val emergency = parcel.readInt()
        publishLight(left, right, emergency)
        if (CanBusDiagnosticLogger.isAcceptingEvents) {
            val diagnostic = "left=$left right=$right emergency=$emergency"
            val decision = lightLogGate.evaluate(
                diagnostic,
                SystemClock.elapsedRealtime(),
                rawCanLoggingEnabled()
            )
            if (decision.shouldLog) {
                CanBusDiagnosticLogger.log(
                    "CALLBACK_LIGHT $diagnostic suppressed=${decision.suppressed}"
                )
            }
        }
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
        if (!CanBusDiagnosticLogger.isAcceptingEvents) {
            // Avanzar el parcel descartando los datos
            for (i in 0 until 28) parcel.readInt()
            parcel.readFloat()
            return
        }

        val values = IntArray(28) { parcel.readInt() }
        val distanceValue = parcel.readFloat()
        val logStr = "frontOn=${values[0]} rearOn=${values[1]} sideOn=${values[2]} unit=${values[3]} " +
            "front=[${values[8]},${values[9]},${values[10]},${values[11]}] " +
            "rear=[${values[12]},${values[13]},${values[14]},${values[15]}] " +
            "left=[${values[16]},${values[17]},${values[18]},${values[19]}] " +
            "right=[${values[20]},${values[21]},${values[22]},${values[23]}] " +
            "show=${values[24]} volume=${values[27]} distance=$distanceValue"
        val decision = radarLogGate.evaluate(
            logStr,
            SystemClock.elapsedRealtime(),
            rawCanLoggingEnabled()
        )
        if (decision.shouldLog) {
            CanBusDiagnosticLogger.log(
                "CALLBACK_RADAR $logStr suppressed=${decision.suppressed}"
            )
        }
    }

    private fun rawCanLoggingEnabled(): Boolean =
        android.util.Log.isLoggable("BBird_CanRaw", android.util.Log.DEBUG)

    private const val CAN_PACKAGE = "com.can.activity"
    private const val CAN_SERVICE_CLASS = "com.can.ui.CanPopWind"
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
    private const val UNKNOWN_INT = Int.MIN_VALUE
    private val UNKNOWN_FLOAT = Float.NaN
    private val HEX_CHARS = "0123456789ABCDEF".toCharArray()
}

private fun Int.asLogValue(): String =
    if (this == Int.MIN_VALUE) "--" else toString()

private fun Parcel.readOptionalInt(): Int =
    if (dataAvail() >= Int.SIZE_BYTES) readInt() else Int.MIN_VALUE

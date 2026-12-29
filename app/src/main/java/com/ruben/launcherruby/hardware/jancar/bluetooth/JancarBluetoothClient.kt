package com.ruben.launcherruby.hardware.jancar.bluetooth

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import com.ruben.launcherruby.hardware.jancar.connection.ServiceReconnectController
import com.ruben.launcherruby.hardware.jancar.connection.pingBinderBounded
import com.ruben.launcherruby.hardware.jancar.connection.transactParcel
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Cliente PASIVO de solo escucha para com.jancar.btservice.bluetooth.IBluetooth (Fase A llamada).
 *
 * En esta radio (Android 9, HFP manos-libres) la llamada vive en el movil y llega por HFP. La API
 * publica de Android para ese rol (BluetoothHeadsetClient) es @SystemApi y exige BLUETOOTH_PRIVILEGED,
 * asi que un launcher normal NO puede leer el caller ID por BT. El servicio OEM Jancar SI lo expone:
 * registramos un IBluetoothCallback y recibimos onCallStatus(status, numero, contacto) y demas eventos.
 *
 * SEGURIDAD — fase segura: este cliente SOLO registra el listener y observa. NUNCA llama a
 * callPhone/hangPhone/rejectPhone/listenPhone ni a ningun comando del modulo BT. Contestar/colgar
 * (Fase B) es otra decision y exige validacion en la radio real.
 *
 * Cada evento se vuelca a CanBusDiagnosticLogger y se publica en un snapshot. Los eventos A2DP e
 * ID3 también alimentan el fallback musical cuando la MediaSession proxy pierde metadata.
 *
 * Codigos verificados contra el stub descompilado de BTN SERVICE
 * (com/jancar/btservice/bluetooth/IBluetooth.java + IBluetoothCallback.java).
 */
object JancarBluetoothClient {
    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.oemBluetoothIpc)
    private val wakeDispatcher = DispatcherProvider.io

    data class BtSnapshot(
        val callStatus: Int = UNKNOWN_INT,
        val callNumber: String = "",
        val callName: String = "",
        val connStatus: Int = UNKNOWN_INT,
        val connDeviceName: String = "",
        val a2dpConnected: Boolean? = null,
        val musicTitle: String = "",
        val musicArtist: String = "",
        val musicAlbum: String = "",
        val musicDurationMs: Long = UNKNOWN_LONG,
        val battery: Int = UNKNOWN_INT,
        val signal: Int = UNKNOWN_INT,
        val lastSampleAtMs: Long = 0L,
        val lastEvent: String = "idle",
        val powerOn: Boolean? = null
    ) {
        fun toDiagnosticLines(nowMs: Long = android.os.SystemClock.elapsedRealtime()): List<String> = listOf(
            "callStatus=${callStatus.orDash()}",
            "callNumberPresent=${callNumber.isNotBlank()}",
            "callNamePresent=${callName.isNotBlank()}",
            "connStatus=${connStatus.orDash()}",
            "connDeviceNamePresent=${connDeviceName.isNotBlank()}",
            "a2dpConnected=${a2dpConnected?.toString() ?: "--"}",
            "musicTitlePresent=${musicTitle.isNotBlank()}",
            "musicArtistPresent=${musicArtist.isNotBlank()}",
            "musicAlbumPresent=${musicAlbum.isNotBlank()}",
            "musicDurationMs=${musicDurationMs.takeIf { it >= 0L }?.toString() ?: "--"}",
            "battery=${battery.orDash()}",
            "signal=${signal.orDash()}",
            "lastEventAgeMs=${if (lastSampleAtMs > 0L) (nowMs - lastSampleAtMs).toString() else "--"}",
            "lastEvent=$lastEvent"
        )

        val isCallActive: Boolean get() = isCallActive(callStatus)

        /** Returns a snapshot with all service-owned state restored to its defaults. */
        internal fun clearedForServiceLoss(): BtSnapshot = BtSnapshot()

        private fun Int.orDash(): String = if (this == UNKNOWN_INT) "--" else toString()
    }

    private val _snapshot = MutableStateFlow(BtSnapshot())
    val snapshot: StateFlow<BtSnapshot> = _snapshot.asStateFlow()

    @Volatile private var bound = false
    @Volatile private var serviceBinder: IBinder? = null
    @Volatile private var listenerReady = false
    @Volatile private var powerAwake = true
    @Volatile private var wakeReady = true
    @Volatile private var powerRevision = 0L
    private val snapshotLock = Any()
    private val serviceBindingLock = Any()
    private var callbackGeneration = 0L
    private var callback: IBinder? = null
    private var deathRecipient: IBinder.DeathRecipient? = null
    private var registrationJob: Job? = null
    private var wakeProbe: Job? = null
    internal val isStartupReady: Boolean
        get() = synchronized(snapshotLock) { powerAwake && wakeReady && serviceBinder != null && callback != null && listenerReady }
    @Volatile private var appContext: Context? = null
    private val reconnect: ServiceReconnectController = ServiceReconnectController.onScope(scope = scope) {
        synchronized(serviceBindingLock) {
            val targetContext = synchronized(snapshotLock) {
                if (!powerAwake) return@onScope
                val current = serviceBinder?.takeIf { it.isBinderAlive }
                if (current != null) {
                    registerCallback(current)
                    null
                } else {
                    appContext
                }
            }
            targetContext?.let { rebindLocked(it, "rebind") }
        }
    }


    /** Binder de callback que el servicio OEM invoca con los eventos BT. Solo lee y registra. */
    private fun createCallback(owner: IBinder, generation: Long): IBinder = object : Binder() {
        init {
            attachInterface(null, CALLBACK_DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(CALLBACK_DESCRIPTOR)
                return true
            }
            if (code !in CB_ON_CONNECT_STATUS..CB_ON_POWER_STATUS) {
                return super.onTransact(code, data, reply, flags)
            }
            return runCatching {
                synchronized(snapshotLock) {
                    if (!powerAwake || !wakeReady ||
                        generation != callbackGeneration || serviceBinder !== owner
                    ) {
                        reply?.writeNoException()
                        return@runCatching true
                    }
                    if (code in CB_ON_CONNECT_STATUS until CB_ON_POWER_STATUS && _snapshot.value.powerOn == false) {
                        data.enforceInterface(CALLBACK_DESCRIPTOR)
                        reply?.writeNoException()
                        return@runCatching true
                    }
                    when (code) {
                        CB_ON_CONNECT_STATUS -> {
                            data.enforceInterface(CALLBACK_DESCRIPTOR)
                            val status = data.readInt(); val addr = data.readString().orEmpty()
                            val name = data.readString().orEmpty()
                            update("onConnectStatus") {
                                val next = it.copy(connStatus = status, connDeviceName = name)
                                if (status == HFP_DISCONNECTED) {
                                    next.copy(callStatus = 0, callNumber = "", callName = "")
                                } else {
                                    next
                                }
                            }
                            log("BT_CONNECT_STATUS status=$status namePresent=${name.isNotBlank()} addrPresent=${addr.isNotBlank()}")
                            reply?.writeNoException(); true
                        }
                        CB_ON_CALL_STATUS -> {
                            data.enforceInterface(CALLBACK_DESCRIPTOR)
                            val status = data.readInt(); val number = data.readString().orEmpty()
                            val contact = data.readString().orEmpty()
                            update("onCallStatus") { it.copy(callStatus = status, callNumber = number, callName = contact) }
                            log("BT_CALL_STATUS status=$status numberPresent=${number.isNotBlank()} namePresent=${contact.isNotBlank()}")
                            reply?.writeNoException(); true
                        }
                        CB_ON_VOICE_CHANGE -> {
                            data.enforceInterface(CALLBACK_DESCRIPTOR)
                            val type = data.readInt()
                            update("onVoiceChange") { it }
                            log("BT_VOICE_CHANGE type=$type")
                            reply?.writeNoException(); true
                        }
                        CB_ON_A2DP_CONNECT_STATUS -> {
                            data.enforceInterface(CALLBACK_DESCRIPTOR)
                            val type = data.readInt(); val stopped = data.readInt() != 0
                            update("onA2DPConnectStatus") {
                                when (type) {
                                    3, 4 -> it.copy(a2dpConnected = true)
                                    0, 1, 2 -> it.withClearedMusic(false)
                                    else -> it
                                }
                            }
                            log("BT_A2DP_STATUS type=$type stopped=$stopped")
                            reply?.writeNoException(); true
                        }
                        CB_ON_MUSIC_ID3 -> {
                            data.enforceInterface(CALLBACK_DESCRIPTOR)
                            val title = data.readString().orEmpty(); val artist = data.readString().orEmpty()
                            val album = data.readString().orEmpty(); val duration = data.readLong()
                            update("onBtMusicId3Info") {
                                it.copy(
                                    musicTitle = title.trim(),
                                    musicArtist = artist.trim(),
                                    musicAlbum = album.trim(),
                                    musicDurationMs = duration
                                )
                            }
                            log("BT_MUSIC_ID3 titlePresent=${title.isNotBlank()} artistPresent=${artist.isNotBlank()} " +
                                "albumPresent=${album.isNotBlank()} durationMs=$duration")
                            reply?.writeNoException(); true
                        }
                        CB_ON_BATTERY -> {
                            data.enforceInterface(CALLBACK_DESCRIPTOR)
                            val value = data.readInt()
                            update("onBtBatteryValue") { it.copy(battery = value) }
                            log("BT_BATTERY value=$value")
                            reply?.writeNoException(); true
                        }
                        CB_ON_SIGNAL -> {
                            data.enforceInterface(CALLBACK_DESCRIPTOR)
                            val value = data.readInt()
                            update("onBtSignalValue") { it.copy(signal = value) }
                            log("BT_SIGNAL value=$value")
                            reply?.writeNoException(); true
                        }
                        CB_ON_POWER_STATUS -> {
                            data.enforceInterface(CALLBACK_DESCRIPTOR)
                            val on = data.readInt() != 0
                            update("onPowerStatus") { if (on) it.copy(powerOn = true) else BtSnapshot(powerOn = false) }
                            log("BT_POWER_STATUS on=$on")
                            reply?.writeNoException(); true
                        }
                        else -> super.onTransact(code, data, reply, flags)
                    }
                }
            }.getOrElse { error ->
                log("BT_CALLBACK_ERROR code=$code ${error.javaClass.simpleName}:${error.message}")
                reply?.writeNoException()
                true
            }
        }
    }

    private fun clearConnection(event: String) {
        val detached = synchronized(snapshotLock) { clearConnectionLocked(event) }
        detached?.let { (oldBinder, oldRecipient) ->
            runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
        }
    }

    private fun clearConnectionLocked(event: String): Pair<IBinder, IBinder.DeathRecipient>? {
        callbackGeneration++
        registrationJob?.cancel()
        registrationJob = null
        val prevBinder = serviceBinder
        val prevRecipient = deathRecipient
        deathRecipient = null
        callback = null
        listenerReady = false
        serviceBinder = null
        update(event) { it.clearedForServiceLoss() }
        return if (prevBinder != null && prevRecipient != null) prevBinder to prevRecipient else null
    }

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            log("IBLUETOOTH_SERVICE_CONNECTED component=$name")
            val setup = synchronized(snapshotLock) {
                if (!bound || !powerAwake) return
                registrationJob?.cancel()
                registrationJob = null
                val prevBinder = serviceBinder
                val prevRecipient = deathRecipient
                listenerReady = false
                serviceBinder = service
                val generation = ++callbackGeneration
                callback = createCallback(service, generation)
                val recipient = IBinder.DeathRecipient {
                    val detached = synchronized(snapshotLock) {
                        if (callbackGeneration != generation || serviceBinder !== service) return@DeathRecipient
                        log("IBLUETOOTH_BINDER_DIED")
                        clearConnectionLocked("binderDied")
                    }
                    detached?.let { (oldBinder, oldRecipient) ->
                        runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
                    }
                    reconnect.schedule()
                }
                deathRecipient = recipient
                Triple(
                    generation,
                    recipient,
                    if (prevBinder != null && prevRecipient != null) prevBinder to prevRecipient else null
                )
            }
            val (generation, recipient, previous) = setup
            previous?.let { (oldBinder, oldRecipient) ->
                runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
            }
            val linked = runCatching { service.linkToDeath(recipient, 0) }.onFailure { error ->
                log("IBLUETOOTH_LINK_DEATH_ERROR ${error.javaClass.simpleName}:${error.message}")
            }.isSuccess
            var linkFailedSchedule = false
            var invalidated: Pair<IBinder, IBinder.DeathRecipient>? = null
            val stillCurrent = synchronized(snapshotLock) {
                if (!linked) {
                    if (serviceBinder === service && callbackGeneration == generation) {
                        invalidated = clearConnectionLocked("linkDeathFailed")
                        linkFailedSchedule = true
                    }
                    false
                } else if (serviceBinder !== service || callbackGeneration != generation) {
                    false
                } else if (!bound || !powerAwake) {
                    invalidated = clearConnectionLocked("connectionInvalidated")
                    false
                } else {
                    reconnect.cancelPending()
                    // A replacement service bypasses the wake probe and may publish during registration.
                    wakeReady = true
                    registerCallback(service)
                    true
                }
            }
            if (!linked) {
                invalidated?.let { (oldBinder, oldRecipient) ->
                    runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
                }
                if (linkFailedSchedule) reconnect.schedule()
            } else if (!stillCurrent) {
                invalidated?.let { (oldBinder, oldRecipient) ->
                    runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
                } ?: runCatching { service.unlinkToDeath(recipient, 0) }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            log("IBLUETOOTH_SERVICE_DISCONNECTED component=$name")
            clearConnection("serviceDisconnected")
            reconnect.schedule()
        }

        override fun onBindingDied(name: ComponentName) {
            log("IBLUETOOTH_BINDING_DIED component=$name")
            releaseDeadBinding("bindingDied")
        }

        override fun onNullBinding(name: ComponentName) {
            log("IBLUETOOTH_NULL_BINDING component=$name")
            releaseDeadBinding("nullBinding")
        }

        private fun releaseDeadBinding(event: String) {
            synchronized(serviceBindingLock) {
                val contextToUnbind = synchronized(snapshotLock) {
                    if (!bound) return
                    bound = false
                    appContext
                }
                clearConnection(event)
                runCatching { contextToUnbind?.unbindService(connection) }
                reconnect.schedule()
            }
        }
    }

    fun start(context: Context) {
        synchronized(serviceBindingLock) { startLocked(context) }
    }

    private fun startLocked(context: Context) {
        val contextApp = context.applicationContext
        val shouldBind = synchronized(snapshotLock) {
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
            log("IBLUETOOTH_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        if (!accepted) {
            synchronized(snapshotLock) { if (serviceBinder == null) bound = false }
            reconnect.schedule()
        }
        log("IBLUETOOTH_BIND_REQUEST accepted=$accepted component=$SERVICE_PACKAGE/$SERVICE_CLASS")
    }

    internal fun setPowerAwake(context: Context, awake: Boolean) {
        val wakeState = synchronized(snapshotLock) {
            if (powerAwake == awake) return
            powerAwake = awake
            val revision = ++powerRevision
            wakeProbe?.cancel()
            wakeProbe = null
            reconnect.setEnabled(awake)
            if (!awake) {
                wakeReady = false
                registrationJob?.cancel()
                registrationJob = null
                update("powerSuspended") { it.clearedForServiceLoss() }
                return
            }
            reconnect.connected()
            appContext ?: return
            val service = serviceBinder
            if (service == null || callback == null) {
                null to revision
            } else {
                (service to callbackGeneration) to revision
            }
        }
        val (serviceWithGen, revision) = wakeState
        if (serviceWithGen == null) {
            synchronized(serviceBindingLock) {
                if (synchronized(snapshotLock) { powerAwake && powerRevision == revision && (serviceBinder == null || !listenerReady) }) {
                    rebindLocked(context.applicationContext, "powerResumedRebind")
                }
            }
            return
        }
        val app = context.applicationContext
        val (service, generation) = serviceWithGen
        fun isCurrentWake() = powerAwake && powerRevision == revision &&
            serviceBinder === service && callbackGeneration == generation
        val job = scope.launch(wakeDispatcher) {
            if (!synchronized(snapshotLock) { isCurrentWake() }) return@launch
            val alive = service.pingBinderBounded()
            synchronized(serviceBindingLock) {
                val deadRebind = synchronized(snapshotLock) {
                    if (!isCurrentWake()) return@launch
                    if (alive) {
                        wakeReady = true
                        if (!listenerReady) registerCallback(service)
                        null
                    } else {
                        val detached = clearConnectionLocked("powerResumedRebind")
                        val hadBound = bound
                        bound = false
                        detached to hadBound
                    }
                }
                if (deadRebind != null) {
                    deadRebind.first?.let { (oldBinder, oldRecipient) ->
                        runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
                    }
                    if (deadRebind.second) runCatching { app.unbindService(connection) }
                    startLocked(app)
                }
            }
        }
        synchronized(snapshotLock) {
            if (isCurrentWake()) wakeProbe = job else job.cancel()
        }
    }

    private fun rebindLocked(context: Context, event: String) {
        val app = context.applicationContext
        val (shouldUnbind, detached) = synchronized(snapshotLock) {
            val hadBound = bound
            bound = false
            hadBound to clearConnectionLocked(event)
        }
        detached?.let { (oldBinder, oldRecipient) ->
            runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
        }
        if (shouldUnbind) runCatching { app.unbindService(connection) }
        startLocked(app)
    }

    internal fun retryIfExhausted() {
        if (!isStartupReady) reconnect.retryIfExhausted()
    }

    private fun registerCallback(service: IBinder): Unit = synchronized(snapshotLock) {
        if (!powerAwake || serviceBinder !== service || registrationJob?.isActive == true) return
        val generation = callbackGeneration
        val listener = callback ?: return
        registrationJob = scope.launch {
            if (synchronized(snapshotLock) { !powerAwake || serviceBinder !== service || callbackGeneration != generation }) {
                return@launch
            }
            val registered = registerListener(service, listener, generation)
            withContext(DispatcherProvider.main) {
                synchronized(snapshotLock) {
                    if (!isActive || !powerAwake || serviceBinder !== service || callbackGeneration != generation) return@withContext
                    listenerReady = registered
                    if (registered) reconnect.connected() else reconnect.schedule()
                }
            }
        }
    }

    private fun registerListener(service: IBinder, listener: IBinder, generation: Long): Boolean {
        val accepted = service.transactParcel(
            descriptor = IBLUETOOTH_DESCRIPTOR,
            code = TRANSACTION_REQUEST_LISTENER,
            onDeadObject = {
                val cleared = synchronized(snapshotLock) {
                    if (serviceBinder === service && callbackGeneration == generation) {
                        clearConnectionLocked("deadObject") to true
                    } else {
                        null to false
                    }
                }
                cleared.first?.let { (oldBinder, oldRecipient) ->
                    runCatching { oldBinder.unlinkToDeath(oldRecipient, 0) }
                }
                if (cleared.second) reconnect.schedule()
            },
            onError = { error -> log("IBLUETOOTH_LISTENER_ERROR ${error.javaClass.simpleName}:${error.message}") },
            write = { it.writeStrongBinder(listener) },
            read = { true }
        )
        return when (accepted) {
            true -> { log("IBLUETOOTH_LISTENER_REGISTERED"); true }
            else -> { log("IBLUETOOTH_LISTENER_REJECTED"); false }
        }
    }

    private inline fun update(event: String, crossinline transform: (BtSnapshot) -> BtSnapshot) {
        _snapshot.update { previous ->
            transform(previous).copy(
                lastSampleAtMs = android.os.SystemClock.elapsedRealtime(),
                lastEvent = event
            )
        }
    }

    private fun BtSnapshot.withClearedMusic(connected: Boolean?) = copy(
        a2dpConnected = connected,
        musicTitle = "",
        musicArtist = "",
        musicAlbum = "",
        musicDurationMs = UNKNOWN_LONG
    )

    private fun log(message: String) = CanBusDiagnosticLogger.log(message)

    /**
     * SOLO DEBUG/PREVIEW: simula una llamada para ver la phone card en el emulador/ajustes sin que
     * llame nadie. NO es un evento real del OEM; solo inyecta un BtSnapshot falso en el mismo flujo
     * que consume la UI. Cada llamada cicla: sin llamada -> entrante -> activa -> sin llamada.
     */
    fun previewCycleCallState() {
        val next = when (_snapshot.value.callStatus) {
            1 -> Triple(4, "+34600111222", "Mamá")   // entrante -> en llamada
            4 -> Triple(0, "", "")                     // en llamada -> sin llamada
            else -> Triple(1, "+34600111222", "Mamá")  // sin llamada -> entrante
        }
        update("preview") {
            it.copy(callStatus = next.first, callNumber = next.second, callName = next.third)
        }
        log("BT_CALL_PREVIEW status=${next.first} namePresent=${next.third.isNotBlank()}")
    }

    private const val SERVICE_PACKAGE = "com.jancar.btservice"
    private const val SERVICE_CLASS = "com.jancar.btservice.bluetooth.BluetoothService"
    private const val SERVICE_ACTION = "com.jancar.btservice.action.bluetooth"
    private const val IBLUETOOTH_DESCRIPTOR = "com.jancar.btservice.bluetooth.IBluetooth"
    private const val CALLBACK_DESCRIPTOR = "com.jancar.btservice.bluetooth.IBluetoothCallback"

    // Solo registro del listener (lectura). Verificado en IBluetooth.java.
    private const val TRANSACTION_REQUEST_LISTENER = 38

    // IBluetoothCallback transaction codes (IBluetoothCallback.java).
    private const val CB_ON_CONNECT_STATUS = 1
    private const val CB_ON_CALL_STATUS = 2
    private const val CB_ON_VOICE_CHANGE = 3
    private const val CB_ON_A2DP_CONNECT_STATUS = 4
    private const val CB_ON_MUSIC_ID3 = 5
    private const val CB_ON_BATTERY = 6
    private const val CB_ON_SIGNAL = 7
    private const val CB_ON_POWER_STATUS = 8

    // IVIBluetooth.CallStatus (com/jancar/sdk/bluetooth/IVIBluetooth.java).
    internal const val CALL_INCOMING = 1
    internal const val CALL_OUTGOING = 2
    internal const val CALL_TALKING = 4
    internal const val CALL_THREE_INCOMING = 5
    internal const val CALL_RETAIN = 6
    internal const val CALL_THREE_OUTGOING = 7
    internal const val CALL_THREE_TALKING = 8
    internal const val CALL_THREE_HANGUP = 9

    fun isCallActive(status: Int): Boolean = when (status) {
        CALL_INCOMING, CALL_OUTGOING, CALL_TALKING,
        CALL_THREE_INCOMING, CALL_RETAIN, CALL_THREE_OUTGOING,
        CALL_THREE_TALKING, CALL_THREE_HANGUP -> true
        else -> false
    }

    private const val INTERFACE_TRANSACTION = 1598968902
    private const val HFP_DISCONNECTED = 0
    private const val UNKNOWN_INT = -1
    private const val UNKNOWN_LONG = -1L
}

package com.ruben.launcherruby.hardware.jancar.radio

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
import com.ruben.launcherruby.features.music.policy.RadioMetadataStabilizer
import com.ruben.launcherruby.features.music.policy.RadioSeekTracker
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.hardware.jancar.connection.BinderSession
import com.ruben.launcherruby.hardware.jancar.connection.BinderSessionIdentity
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Cliente de com.jancar.services.radio.IRadio.
 *
 * Objetivo de diagnóstico (Fase 1 OEM, ver informe_codex_canbus): descubrir si la radio FM
 * nativa expone frecuencia / banda / nombre RDS de emisora SIN que el launcher tome el control.
 * La pregunta abierta que esto responde en la radio real es: ¿responden los getters
 * (getFreq/getBand/getPSText/isStereo) cuando la app OEM ya tiene la radio abierta, sin que
 * nosotros llamemos a open()?
 *
 * Por defecto solo invoca getters. Las únicas escrituras son operaciones explícitas de continuidad:
 * reabrir la fuente que la Activity OEM apaga en onDestroy y buscar la emisora anterior/siguiente.
 * Nunca cierra la radio desde callbacks de ciclo de vida.
 *
 * Códigos de transacción verificados contra el stub descompilado
 * JANCAR IVI SERVICES/sources/com/jancar/services/radio/IRadio.java.
 */
object JancarRadioClient {

    data class RadioSnapshot(
        val freqRaw: Int = UNKNOWN_INT,
        val band: Int = UNKNOWN_INT,
        val stationName: String = "",
        val stereo: Boolean? = null,
        val seeking: Boolean = false,
        val lastSampleAtMs: Long = 0L,
        val lastEvent: String = "idle"
    ) {
        val hasKnownFrequency: Boolean
            get() = freqRaw != UNKNOWN_INT

        /** Frecuencia FM lista para UI; vacía para valores desconocidos o bandas no FM. */
        val fmFrequencyLabel: String
            get() = freqFmGuess().takeUnless { it == "--" }?.let { "$it MHz" }.orEmpty()

        /** ¿Algún getter devolvió dato útil sin necesidad de abrir el tuner? Pregunta clave del test real. */
        val gettersRespondedWithoutOpen: Boolean
            get() = freqRaw != UNKNOWN_INT || band != UNKNOWN_INT ||
                stationName.isNotBlank() || stereo != null

        fun toDiagnosticLines(nowMs: Long = android.os.SystemClock.elapsedRealtime()): List<String> = listOf(
            "freqRaw=${freqRaw.orDash()}",
            "freqFmGuess=${freqFmGuess()}",
            "band=${band.orDash()}",
            "stationName=${stationName.ifBlank { "--" }}",
            "stereo=${stereo?.toString() ?: "--"}",
            "gettersRespondedWithoutOpen=$gettersRespondedWithoutOpen",
            "lastSampleAgeMs=${if (lastSampleAtMs > 0L) (nowMs - lastSampleAtMs).toString() else "--"}",
            "lastEvent=$lastEvent"
        )

        // IRadio uses kHz, including European 50 kHz steps.
        private fun freqFmGuess(): String {
            if (freqRaw !in FM_MIN_RAW_KHZ..FM_MAX_RAW_KHZ) return "--"
            return (freqRaw / 1_000.0).toString()
        }

        internal fun samePresentationAs(other: RadioSnapshot): Boolean =
            freqRaw == other.freqRaw && band == other.band && stationName == other.stationName &&
                stereo == other.stereo && seeking == other.seeking

        private fun Int.orDash(): String = if (this == UNKNOWN_INT) "--" else toString()
    }

    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.oemRadioIpc)
    private val wakeDispatcher = DispatcherProvider.io
    private val _snapshot = MutableStateFlow(RadioSnapshot())
    val snapshot: StateFlow<RadioSnapshot> = _snapshot.asStateFlow()
    private val metadataStabilizer = RadioMetadataStabilizer(UNKNOWN_INT)
    private val seekTracker = RadioSeekTracker(SEEK_TIMEOUT_MS, UNKNOWN_INT)

    @Volatile private var bound = false
    @Volatile private var powerAwake = true
    @Volatile private var powerRevision = 0L
    private val bindingLock = Any()
    private val serviceBindingLock = Any()
    private val binderSession = BinderSession(bindingLock)
    private val binder: IBinder? get() = binderSession.binder
    private val connectionGeneration: Long get() = binderSession.generation
    internal val isStartupReady: Boolean get() = synchronized(bindingLock) {
        binder != null && _snapshot.value.lastSampleAtMs > 0L
    }
    @Volatile private var appContext: Context? = null
    private var wakeProbe: Job? = null
    private val reconnect: ServiceReconnectController = ServiceReconnectController.onScope(scope = scope) {
        synchronized(serviceBindingLock) {
            val (context, shouldUnbind) = synchronized(bindingLock) {
                if (!powerAwake) return@onScope
                val ctx = appContext ?: return@onScope
                val hadBound = bound
                bound = false
                ctx to hadBound
            }
            if (shouldUnbind) runCatching { context.unbindService(connection) }
            startLocked(context)
        }
    }

    internal fun retryIfExhausted() {
        if (!isStartupReady) reconnect.retryIfExhausted()
    }

    private var pollJob: Job? = null
    private var seekFeedbackJob: Job? = null

    private val continuityCallback = object : Binder() {
        init {
            attachInterface(null, RADIO_CALLBACK_DESCRIPTOR)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(RADIO_CALLBACK_DESCRIPTOR)
                return true
            }
            if (code !in RADIO_CALLBACK_FIRST_TRANSACTION..RADIO_CALLBACK_LAST_TRANSACTION) {
                return super.onTransact(code, data, reply, flags)
            }
            return runCatching {
                data.enforceInterface(RADIO_CALLBACK_DESCRIPTOR)
                reply?.writeNoException()
                true
            }.getOrElse { error ->
                CanBusDiagnosticLogger.log(
                    "IRADIO_CALLBACK_ERROR code=$code ${error.javaClass.simpleName}:${error.message}"
                )
                reply?.writeNoException()
                true
            }
        }
    }

    private val connection: ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            CanBusDiagnosticLogger.log("IRADIO_SERVICE_CONNECTED component=$name")
            val (generation, prevDetached) = synchronized(bindingLock) {
                if (!bound || !powerAwake) return
                val detached = clearConnectionLocked("service_connected")
                connectionGeneration to detached
            }
            binderSession.unlink(prevDetached)
            val identity = binderSession.attach(service) { onBinderDied(it) }
            if (identity == null) {
                val detached = synchronized(bindingLock) {
                    if (connectionGeneration == generation) clearConnectionLocked("link_death_failed") to true
                    else null to false
                }
                binderSession.unlink(detached.first)
                if (detached.second) reconnect.schedule()
                return
            }
            var invalidated: Pair<IBinder, IBinder.DeathRecipient>? = null
            synchronized(bindingLock) {
                if (!binderSession.isCurrent(identity)) return
                if (!bound || !powerAwake) {
                    invalidated = binderSession.detachLocked(incrementGeneration = true)
                    return@synchronized
                }
                reconnect.connected()
                startPolling()
            }
            binderSession.unlink(invalidated)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            CanBusDiagnosticLogger.log("IRADIO_SERVICE_DISCONNECTED component=$name")
            clearConnection("service_disconnected")
            reconnect.schedule()
        }

        override fun onBindingDied(name: ComponentName) {
            CanBusDiagnosticLogger.log("IRADIO_BINDING_DIED component=$name")
            releaseDeadBinding("binding_died")
        }

        override fun onNullBinding(name: ComponentName) {
            CanBusDiagnosticLogger.log("IRADIO_NULL_BINDING component=$name")
            releaseDeadBinding("null_binding")
        }

        private fun releaseDeadBinding(event: String) {
            scope.launch {
                synchronized(serviceBindingLock) {
                    val (contextToUnbind, detached) = synchronized(bindingLock) {
                        if (!bound) return@launch
                        bound = false
                        appContext to clearConnectionLocked(event)
                    }
                    binderSession.unlink(detached)
                    runCatching { contextToUnbind?.unbindService(connection) }
                    reconnect.schedule()
                }
            }
        }
    }

    fun start(context: Context) {
        synchronized(serviceBindingLock) { startLocked(context) }
    }

    private fun startLocked(context: Context) {
        val contextApp = context.applicationContext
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
            CanBusDiagnosticLogger.log("IRADIO_BIND_ERROR ${error.javaClass.simpleName}:${error.message}")
        }.getOrDefault(false)
        if (!accepted) {
            synchronized(bindingLock) { if (binder == null) bound = false }
            reconnect.schedule()
        }
        CanBusDiagnosticLogger.log("IRADIO_BIND_REQUEST accepted=$accepted component=$SERVICE_PACKAGE/$SERVICE_CLASS")
    }

    internal fun setPowerAwake(context: Context, awake: Boolean) {
        val wakeState = synchronized(bindingLock) {
            if (powerAwake == awake) return
            powerAwake = awake
            val revision = ++powerRevision
            wakeProbe?.cancel()
            wakeProbe = null
            reconnect.setEnabled(awake)
            if (!awake) {
                resetTransientState()
                publish(RadioSnapshot(lastEvent = "power_suspended"))
                return
            }
            reconnect.connected()
            appContext ?: return
            val service = binder
            if (service == null) {
                null to revision
            } else {
                (service to connectionGeneration) to revision
            }
        }
        val (serviceWithGen, revision) = wakeState
        if (serviceWithGen == null) {
            synchronized(serviceBindingLock) {
                val shouldUnbind = synchronized(bindingLock) {
                    if (!powerAwake || powerRevision != revision || binder != null) return@synchronized false
                    val hadBound = bound
                    bound = false
                    hadBound
                }
                if (shouldUnbind) runCatching { context.applicationContext.unbindService(connection) }
                if (synchronized(bindingLock) { powerAwake && powerRevision == revision && binder == null }) {
                    startLocked(context)
                }
            }
            return
        }
        val (service, generation) = serviceWithGen
        fun isCurrentWake() = powerAwake && powerRevision == revision &&
            binder === service && connectionGeneration == generation
        val job = scope.launch(wakeDispatcher) {
            if (!synchronized(bindingLock) { isCurrentWake() }) return@launch
            val alive = service.pingBinderBounded()
            synchronized(serviceBindingLock) {
                val deadRebind = synchronized(bindingLock) {
                    if (!isCurrentWake()) return@launch
                    if (alive) {
                        startPolling()
                        null
                    } else {
                        val detached = clearConnectionLocked("wake_dead")
                        val hadBound = bound
                        bound = false
                        detached to hadBound
                    }
                }
                if (deadRebind != null) {
                    binderSession.unlink(deadRebind.first)
                    if (deadRebind.second) runCatching { context.applicationContext.unbindService(connection) }
                    startLocked(context)
                }
            }
        }
        synchronized(bindingLock) {
            if (isCurrentWake()) wakeProbe = job else job.cancel()
        }
    }

    fun captureSnapshot() {
        scope.launch { readRadio() }
    }

    /** Starts bounded UI feedback for either the Binder seek or its service fallback. */
    fun beginSeekFeedback(): Unit = synchronized(bindingLock) {
        if (!powerAwake || !JancarMcuEventMonitor.state.value.powerAwake) return
        val generation = connectionGeneration
        val nowMs = android.os.SystemClock.elapsedRealtime()
        seekTracker.start(_snapshot.value.freqRaw, nowMs)
        publish(_snapshot.value.copy(seeking = true, lastEvent = "seek_requested"))
        seekFeedbackJob?.cancel()
        seekFeedbackJob = scope.launch {
            delay(SEEK_TIMEOUT_MS)
            synchronized(bindingLock) {
                if (!powerAwake || !JancarMcuEventMonitor.state.value.powerAwake ||
                    connectionGeneration != generation) return@launch
                val stillSeeking = seekTracker.update(
                    _snapshot.value.freqRaw,
                    android.os.SystemClock.elapsedRealtime()
                )
                if (!stillSeeking && _snapshot.value.seeking) {
                    publish(_snapshot.value.copy(seeking = false, lastEvent = "seek_timeout"))
                }
            }
        }
    }

    /** Recupera la fuente FM que la Activity OEM apaga al destruirse. */
    suspend fun reopenForContinuity(packageName: String, frequency: Int): Boolean {
        val power = com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value
        if (!power.powerAwake || !powerAwake || packageName.isBlank()) return false
        return withContext(DispatcherProvider.oemRadioIpc) {
            val (currentBinder, generation) = synchronized(bindingLock) {
                if (!powerAwake) return@withContext false
                val owner = binder ?: return@withContext false
                owner to connectionGeneration
            }
            fun recoveryStillAllowed(afterOpen: Boolean = false): Boolean =
                isActive && JancarMediaSourceClient.snapshot.value.let { sample ->
                    sample.isCurrent(android.os.SystemClock.elapsedRealtime(), power.powerRevision) &&
                        (JancarMediaSourceClient.isNoMediaSource(sample.source) ||
                            (afterOpen && JancarMediaSourceClient.isRadioSource(sample.source)))
                } && JancarMcuEventMonitor.state.value.let {
                    it.powerAwake && it.powerRevision == power.powerRevision &&
                        !com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient.snapshot.value.isCallActive
                } && synchronized(bindingLock) {
                    powerAwake && binder === currentBinder && connectionGeneration == generation
                }
            if (!recoveryStillAllowed()) return@withContext false
            val opened = transactUnit(currentBinder, generation, TRANSACTION_OPEN) { data ->
                data.writeStrongBinder(continuityCallback)
                data.writeString(packageName)
            }
            if (!recoveryStillAllowed(afterOpen = true)) return@withContext false
            val frequencyRestored = if (opened && frequency != UNKNOWN_INT) {
                transactUnit(currentBinder, generation, TRANSACTION_SET_FREQ) { data -> data.writeInt(frequency) }
            } else {
                opened
            }
            CanBusDiagnosticLogger.log(
                "IRADIO_CONTINUITY_OPEN package=$packageName opened=$opened " +
                    "freq=$frequency restored=$frequencyRestored"
            )
            if (opened) readRadio()
            opened && frequencyRestored
        }
    }

    /** Solicita búsqueda de emisora en el servicio OEM; el FmService queda como fallback externo. */
    fun requestSeek(forward: Boolean, onFailure: () -> Unit = {}): Boolean {
        val power = JancarMcuEventMonitor.state.value
        if (!powerAwake || !power.powerAwake) return false
        val (currentBinder, frequency, generation) = synchronized(bindingLock) {
            if (!powerAwake) return false
            val owner = binder ?: return false
            val freq = _snapshot.value.freqRaw.takeIf { it != UNKNOWN_INT } ?: return false
            Triple(owner, freq, connectionGeneration)
        }
        fun stillCurrent(): Boolean = synchronized(bindingLock) {
            val currentPower = JancarMcuEventMonitor.state.value
            powerAwake && currentPower.powerAwake && currentPower.powerRevision == power.powerRevision &&
                binder === currentBinder && connectionGeneration == generation
        }
        scope.launch {
            if (!stillCurrent()) return@launch
            val code = if (forward) TRANSACTION_SCAN_UP else TRANSACTION_SCAN_DOWN
            val accepted = transactUnit(currentBinder, generation, code) { data -> data.writeInt(frequency) }
            CanBusDiagnosticLogger.log(
                "IRADIO_SEEK direction=${if (forward) "next" else "previous"} " +
                    "freq=$frequency accepted=$accepted"
            )
            if (!stillCurrent()) return@launch
            if (accepted) readRadio() else withContext(DispatcherProvider.main) {
                if (stillCurrent()) onFailure()
            }
        }
        return true
    }

    /**
     * Vuelca el snapshot actual al log CAN de forma incondicional. [readRadio] sólo registra
     * cambios, así que una radio estable no dejaría ninguna línea; esto garantiza al menos una
     * instantánea (freq/banda/emisora/estéreo) al arrancar la sesión, aunque el binder no esté
     * enlazado todavía (en ese caso queda el snapshot por defecto "--", que también es dato útil).
     */
    fun logSnapshotToCan() {
        val lines = _snapshot.value.toDiagnosticLines().joinToString(" ")
        CanBusDiagnosticLogger.log("IRADIO_SNAPSHOT $lines")
    }

    private fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            JancarMcuEventMonitor.state.map { it.powerAwake to it.powerRevision }
                .distinctUntilChanged().collectLatest { (awake, _) ->
                    if (!awake) return@collectLatest
                    JancarMediaSourceClient.source
                        .map(JancarMediaSourceClient::isRadioSource)
                        .distinctUntilChanged().collectLatest { active ->
                            // Keep a snapshot at connection/source changes; only FM needs periodic reads.
                            readRadio()
                            while (active && isActive) {
                                delay(POLL_INTERVAL_MS)
                                readRadio()
                            }
                        }
                }
        }
    }

    private fun readRadio() {
        val power = JancarMcuEventMonitor.state.value
        if (!power.powerAwake) return
        val (currentBinder, generation) = synchronized(bindingLock) {
            (binder ?: return) to connectionGeneration
        }
        fun isCurrent(): Boolean = synchronized(bindingLock) {
            val currentPower = JancarMcuEventMonitor.state.value
            powerAwake && currentPower.powerAwake && currentPower.powerRevision == power.powerRevision &&
                binder === currentBinder && connectionGeneration == generation
        }
        if (!isCurrent()) return
        val freq = readInt(currentBinder, generation, TRANSACTION_GET_FREQ)
        if (!isCurrent()) return
        val band = readInt(currentBinder, generation, TRANSACTION_GET_BAND)
        if (!isCurrent()) return
        val stereo = readBoolean(currentBinder, generation, TRANSACTION_IS_STEREO)
        if (!isCurrent()) return
        // getPSText(int freq): el nombre RDS depende de la frecuencia actual.
        val stationRead = if (freq != UNKNOWN_INT) {
            readStringWithIntArg(currentBinder, generation, TRANSACTION_GET_PS_TEXT, freq).orEmpty().trim()
        } else {
            ""
        }
        val nowMs = android.os.SystemClock.elapsedRealtime()
        synchronized(bindingLock) {
            if (!isCurrent()) return
            val station = metadataStabilizer.resolve(freq, stationRead)
            val seeking = seekTracker.update(freq, nowMs)

            val next = RadioSnapshot(
                freqRaw = freq,
                band = band,
                stationName = station,
                stereo = stereo,
                seeking = seeking,
                lastSampleAtMs = nowMs,
                lastEvent = "poll"
            )
            val changed = !next.samePresentationAs(_snapshot.value)
            publish(next)
            if (changed && CanBusDiagnosticLogger.state.value.active) {
                CanBusDiagnosticLogger.log(
                    "IRADIO_SAMPLE freq=${freq.takeIf { it != UNKNOWN_INT } ?: "--"} " +
                        "band=${band.takeIf { it != UNKNOWN_INT } ?: "--"} " +
                        "station=${station.ifBlank { "--" }} stereo=${stereo ?: "--"}"
                )
            }
        }
    }

    private fun publish(snapshot: RadioSnapshot) {
        _snapshot.value = snapshot
    }

    private fun clearConnection(event: String, invalidateSession: Boolean = true) {
        val detached = synchronized(bindingLock) { clearConnectionLocked(event, invalidateSession) }
        binderSession.unlink(detached)
    }

    private fun clearConnectionLocked(
        event: String,
        invalidateSession: Boolean = true
    ): Pair<IBinder, IBinder.DeathRecipient>? {
        val detached = if (invalidateSession) binderSession.detachLocked(incrementGeneration = true) else null
        resetTransientState()
        publish(RadioSnapshot(lastEvent = event))
        return detached
    }

    private fun onBinderDied(identity: BinderSessionIdentity) {
        val detached = synchronized(bindingLock) {
            if (!powerAwake || binder != null || connectionGeneration != identity.generation + 1) return
            CanBusDiagnosticLogger.log("IRADIO_BINDER_DIED")
            clearConnectionLocked("binder_died", invalidateSession = false)
        }
        binderSession.unlink(detached)
        reconnect.schedule()
    }

    private fun resetTransientState() {
        pollJob?.cancel()
        pollJob = null
        seekFeedbackJob?.cancel()
        seekFeedbackJob = null
        metadataStabilizer.reset()
        seekTracker.reset()
    }

    private fun readInt(binder: IBinder, generation: Long, code: Int): Int =
        transact(binder, generation, code) { reply -> reply.readInt() } ?: UNKNOWN_INT

    private fun readBoolean(binder: IBinder, generation: Long, code: Int): Boolean? =
        transact(binder, generation, code) { reply -> reply.readInt() != 0 }

    private fun readStringWithIntArg(binder: IBinder, generation: Long, code: Int, arg: Int): String? =
        transact(binder, generation, code, writeArgs = { data -> data.writeInt(arg) }) { reply -> reply.readString() }

    private inline fun <T> transact(
        binder: IBinder,
        generation: Long,
        code: Int,
        noinline writeArgs: (Parcel) -> Unit = {},
        crossinline readReply: (Parcel) -> T
    ): T? = binder.transactParcel(
        descriptor = RADIO_DESCRIPTOR,
        code = code,
        onDeadObject = { handleDeadBinder(binder, generation) },
        onError = { error -> CanBusDiagnosticLogger.log("IRADIO_READ_ERROR code=$code ${error.javaClass.simpleName}:${error.message}") },
        write = writeArgs,
        read = readReply
    )

    private fun transactUnit(
        currentBinder: IBinder,
        generation: Long,
        code: Int,
        writeArgs: (Parcel) -> Unit = {}
    ): Boolean = currentBinder.transactParcel(
        descriptor = RADIO_DESCRIPTOR,
        code = code,
        onDeadObject = { handleDeadBinder(currentBinder, generation) },
        onError = { error ->
            CanBusDiagnosticLogger.log("IRADIO_CONTROL_ERROR code=$code ${error.javaClass.simpleName}:${error.message}")
        },
        write = writeArgs,
        read = { true }
    ) == true

    private fun handleDeadBinder(deadBinder: IBinder, generation: Long) {
        val detached = synchronized(bindingLock) {
            if (!binderSession.isCurrent(deadBinder, generation)) return
            clearConnectionLocked("dead_object")
        }
        binderSession.unlink(detached)
        reconnect.schedule()
    }

    private const val SERVICE_PACKAGE = "com.jancar.services"
    private const val SERVICE_CLASS = "com.jancar.services.radio.RadioService"
    private const val SERVICE_ACTION = "com.jancar.services.action.radio"
    private const val RADIO_DESCRIPTOR = "com.jancar.services.radio.IRadio"
    private const val RADIO_CALLBACK_DESCRIPTOR = "com.jancar.services.radio.IRadioCallback"

    // Escrituras verificadas contra IRadio.Stub de JANCAR IVI SERVICES.
    private const val TRANSACTION_OPEN = 1
    private const val TRANSACTION_SET_FREQ = 3
    private const val TRANSACTION_SCAN_UP = 8
    private const val TRANSACTION_SCAN_DOWN = 9
    private const val RADIO_CALLBACK_FIRST_TRANSACTION = 1
    private const val RADIO_CALLBACK_LAST_TRANSACTION = 30

    // Solo getters. Verificados en IRadio.java (constantes static final int explícitas).
    private const val TRANSACTION_GET_FREQ = 4
    private const val TRANSACTION_GET_BAND = 6
    private const val TRANSACTION_GET_PS_TEXT = 22
    private const val TRANSACTION_IS_STEREO = 32

    private const val UNKNOWN_INT = -1
    private const val FM_MIN_RAW_KHZ = 65_000
    private const val FM_MAX_RAW_KHZ = 110_000
    private const val POLL_INTERVAL_MS = 1_000L
    private const val SEEK_TIMEOUT_MS = 3_000L
}

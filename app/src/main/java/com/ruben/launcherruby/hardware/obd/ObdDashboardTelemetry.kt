package com.ruben.launcherruby.hardware.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformLatest
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

internal data class ObdDashboardReading(
    val rpm: Int? = null,
    val mapKpa: Int? = null,
    val barometricKpa: Int? = null,
    val coolantC: Int? = null,
    val intakeC: Int? = null,
    val oilC: Int? = null,
    val loadPercent: Float? = null,
    val throttlePercent: Float? = null,
    val moduleVoltage: Float? = null,
    val adapterVoltage: Float? = null
) {
    val hasEcuData: Boolean
        get() = rpm != null || mapKpa != null || barometricKpa != null || coolantC != null ||
            intakeC != null || oilC != null || loadPercent != null || throttlePercent != null || moduleVoltage != null

    val boostBar: Float?
        get() {
            val map = mapKpa?.takeIf { it > 0 } ?: return null
            val barometric = barometricKpa?.takeIf { it > 0 } ?: return null
            return (map - barometric).coerceAtLeast(0) / 100f
        }
}

internal object ObdDashboardTelemetry {
    private enum class Pid(val id: Int, val command: String, val unit: String, val recordingOnly: Boolean = false) {
        RPM(0x0C, "010C", "rpm"), MAP(0x0B, "010B", "kPa"),
        COOLANT(0x05, "0105", "C"), INTAKE(0x0F, "010F", "C"), OIL(0x5C, "015C", "C"),
        LOAD(0x04, "0104", "%"), THROTTLE(0x11, "0111", "%"),
        BAROMETRIC(0x33, "0133", "kPa"), VOLTAGE(0x42, "0142", "V"),
        SPEED(0x0D, "010D", "km/h", true), FUEL_RATE(0x5E, "015E", "L/h", true),
        MAF(0x10, "0110", "g/s", true)
    }

    val RECORDING_PIDS: Set<String> = Pid.entries.filter { it.recordingOnly }.map { it.command }.toSet()

    private var liveApp: Context? = null
    private var liveScope: CoroutineScope? = null
    private var liveSession: ObdDashboardSession? = null

    @Synchronized
    fun live(context: Context): ObdDashboardSession {
        val app = context.applicationContext
        liveSession?.takeIf { liveApp === app }?.let { return it }
        liveScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.mainImmediate)
        val prefs = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val power = JancarMcuEventMonitor.state
        return ObdDashboardSession(
            scope,
            selectedAdapter(prefs),
            power,
            currentSelection = { configuredAdapter(prefs) }
        ) { saved, fap -> readings(app, saved, fap, power) }.also {
            liveApp = app
            liveScope = scope
            liveSession = it
        }
    }

    fun hasConfiguredAdapter(prefs: SharedPreferences): Boolean = !configuredAdapter(prefs).isNullOrBlank()

    private fun configuredAdapter(prefs: SharedPreferences): String? =
        prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null)
            .takeIf { prefs.getBoolean(Prefs.Key.OBD_ENABLED, Prefs.Default.OBD_ENABLED) }

    internal fun selectedAdapter(prefs: SharedPreferences): Flow<String?> = callbackFlow {
        fun publish() { trySend(configuredAdapter(prefs)) }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == Prefs.Key.OBD_ENABLED || key == Prefs.Key.OBD_DASHBOARD_ADAPTER) publish()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        publish()
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate()

    @Synchronized
    fun remember(prefs: SharedPreferences, kind: ObdConnectionKind, address: String) {
        val selected = "$kind|$address"
        if (prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null) != selected) liveSession?.fap?.clear()
        prefs.edit().putString(Prefs.Key.OBD_DASHBOARD_ADAPTER, selected).apply()
    }

    @Synchronized
    fun forget(prefs: SharedPreferences) {
        liveSession?.fap?.clear()
        prefs.edit().remove(Prefs.Key.OBD_DASHBOARD_ADAPTER).apply()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun <T> observe(
        readings: Flow<T?>,
        onReading: (T?) -> Unit,
        power: StateFlow<McuState>
    ) {
        var nextToken = 0L
        val currentToken = MutableStateFlow<Pair<Long, Long>?>(null)
        power.map { state -> if (state.powerAwake) state.reverseActive to state.powerRevision else null }
            .distinctUntilChanged()
            .transformLatest { state ->
                if (state == null) {
                    emit(null)
                } else if (state.first) {
                    onReading(null)
                    delay(REVERSE_DEBOUNCE_MS)
                    emit(null)
                } else {
                    emit(state.second)
                }
            }
            .distinctUntilChanged()
            .map { revision -> if (revision != null) ++nextToken to revision else null }
            .onEach { token ->
                currentToken.value = token
                onReading(null)
            }
            .collectLatest { token ->
                if (token == null) return@collectLatest
                try {
                    readings.collect { reading ->
                        val state = power.value
                        if (currentToken.value == token && state.powerAwake && !state.reverseActive && state.powerRevision == token.second) {
                            onReading(reading)
                        }
                    }
                } finally {
                    onReading(null)
                }
            }
    }

    @SuppressLint("MissingPermission")
    private fun readings(
        context: Context,
        saved: String,
        fap: C4FapState,
        power: StateFlow<McuState> = JancarMcuEventMonitor.state
    ): Flow<ObdLiveState?> {
        var adapterVoltageEnabled = true
        return flow<ObdLiveState?> {
            val kind = ObdConnectionKind.entries.find { it.name == saved.substringBefore('|') }
            val address = saved.substringAfter('|', "")
            if (kind == null || !BluetoothAdapter.checkBluetoothAddress(address)) {
                emit(ObdLiveState.unavailable)
                return@flow
            }

            suspend fun reportFailure(failure: ObdLiveFailure, pids: Map<String, ObdPidReading?> = emptyMap()) {
                val details = "OBD_CONNECTION transport=$kind result=${failure.name} sampleElapsedMs=${SystemClock.elapsedRealtime()}"
                ObdDiagnosticRecording.log(ObdDiagnosticRecording.sessionId, details)
                CanBusDiagnosticLogger.logObd(details)
                emit(ObdLiveState(ObdLiveStage.UNAVAILABLE, pids = pids, failure = failure))
            }

            var backoffMs = RETRY_DELAY_MS
            while (currentCoroutineContext().isActive) {
                val hadAdapterVoltage = adapterVoltageEnabled
                var recoveringFap = false
                try {
                    emit(ObdLiveState(ObdLiveStage.CONNECTING))
                    val adapter = ObdDiscovery(context).adapter ?: run {
                        reportFailure(ObdLiveFailure.BLUETOOTH_UNAVAILABLE)
                        return@flow
                    }
                    if (!adapter.isEnabled) {
                        reportFailure(ObdLiveFailure.BLUETOOTH_DISABLED)
                    } else {
                        val device = adapter.getRemoteDevice(address)
                        val port = when (kind) {
                            ObdConnectionKind.CLASSIC -> ClassicObdTransport(device)
                            ObdConnectionKind.BLE -> BleObdTransport(context, device)
                        }
                        var loggedAt = SystemClock.elapsedRealtime() - LOG_INTERVAL_MS
                        ObdDiagnosticRecording.log(ObdDiagnosticRecording.sessionId, "OBD_ADAPTER transport=$kind")
                        val pids = linkedMapOf<String, ObdPidReading?>()
                        val awaiting = linkedSetOf<String>()
                        val supportedPids = linkedSetOf<String>()
                        val unsupportedPids = linkedMapOf<String, ObdPidReading?>()
                        poll(
                            port, { adapterVoltageEnabled }, { adapterVoltageEnabled = false },
                            stage = {
                                if (it == ObdLiveStage.UNAVAILABLE) {
                                    pids.clear()
                                    awaiting.clear()
                                }
                                emit(ObdLiveState(it))
                            },
                            onCapabilities = { supported, unsupported ->
                                supportedPids.addAll(supported)
                                awaiting.addAll(supported)
                                for (command in unsupported) {
                                    pids[command] = null
                                    unsupportedPids[command] = null
                                }
                            },
                            onPid = { command, value ->
                                awaiting.remove(command)
                                pids[command] = value
                            },
                            onRecordingChanged = {
                                for (command in RECORDING_PIDS) {
                                    if (pids[command] != null) pids.remove(command)
                                    if (command in supportedPids) awaiting.add(command)
                                }
                            },
                            onEcuLive = {
                                readAutomaticFap(port, saved, fap, power) {
                                    recoveringFap = true
                                    pids.clear()
                                    pids.putAll(unsupportedPids)
                                    awaiting.addAll(supportedPids)
                                    emit(ObdLiveState(ObdLiveStage.READING_FAP))
                                }.also { recoveringFap = false }
                            },
                            clockMs = SystemClock::elapsedRealtime
                        ) { sample ->
                            if (sample != null) backoffMs = RETRY_DELAY_MS
                            val now = SystemClock.elapsedRealtime()
                            val live = sample?.hasEcuData == true ||
                                (ObdDiagnosticRecording.sessionId != null && pids.any { (command, value) ->
                                    command in RECORDING_PIDS && value?.status == ObdPidStatus.OK &&
                                        now - value.receivedAtMs in 0..2_000L
                                })
                            emit(ObdLiveState(if (live) ObdLiveStage.LIVE else ObdLiveStage.UNAVAILABLE,
                                sample, pids.toMap(), awaiting.toSet()))
                            if (sample != null && now - loggedAt >= LOG_INTERVAL_MS) {
                                loggedAt = now
                                CanBusDiagnosticLogger.logObd("LIVE $sample")
                            }
                        }
                        reportFailure(ObdLiveFailure.ECU_UNAVAILABLE, unsupportedPids.toMap())
                    }
                } catch (_: FapInterrupted) {
                    recoveringFap = false
                    power.first { it.powerAwake && !it.reverseActive }
                    continue
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    reportFailure(ObdLiveFailure.ADAPTER_TIMEOUT)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: SecurityException) {
                    reportFailure(ObdLiveFailure.PERMISSION)
                } catch (failure: Exception) {
                    currentCoroutineContext().ensureActive()
                    reportFailure(when (failure) {
                        is ObdWriteTimeoutException -> ObdLiveFailure.ADAPTER_TIMEOUT
                        is ObdIdentityException -> ObdLiveFailure.UNRECOGNIZED_ADAPTER
                        else -> ObdLiveFailure.TRANSPORT
                    })
                }
                if ((recoveringFap && fap.current() != null) || (hadAdapterVoltage && !adapterVoltageEnabled)) continue
                delay(backoffMs)
                backoffMs = (backoffMs + RETRY_DELAY_MS).coerceAtMost(MAX_RETRY_DELAY_MS)
            }
        }.flowOn(DispatcherProvider.io).conflate()
    }

    private class FapInterrupted : IOException("FAP interrupted by vehicle state")

    internal suspend fun readAutomaticFap(
        port: ObdTransport,
        adapter: String,
        fap: C4FapState,
        power: StateFlow<McuState> = JancarMcuEventMonitor.state,
        publishContext: kotlin.coroutines.CoroutineContext = DispatcherProvider.mainImmediate,
        onStart: suspend () -> Unit
    ): Boolean {
        val revision = power.value.powerRevision
        if (!fap.canReadAutomatically(adapter, revision)) return false
        val recording = ObdDiagnosticRecording.sessionId
        val trace = recording?.let { id ->
            ObdTrace { event -> ObdDiagnosticRecording.log(id, "OBD_FAP $event") }
        }
        var result: C4FapResult? = null
        onStart()
        try {
            supervisorScope {
                val interrupted = async(start = CoroutineStart.UNDISPATCHED) {
                    power.first { !it.powerAwake || it.reverseActive || it.powerRevision != revision }
                }
                val exchange = async(start = CoroutineStart.LAZY) {
                    ObdProbe.readC4FapDuringPolling(port, trace) { result = it }
                }
                try {
                    select<Unit> {
                        interrupted.onAwait { throw FapInterrupted() }
                        exchange.onAwait { }
                    }
                } finally {
                    interrupted.cancel()
                    exchange.cancel()
                }
            }
        } catch (interrupted: FapInterrupted) {
            result = null
            throw interrupted
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            if (result == null) {
                result = if (failure is TimeoutCancellationException || failure is ObdWriteTimeoutException) {
                    C4FapResult.TimedOut
                } else C4FapResult.Unavailable
            }
            throw failure
        } finally {
            result?.let { outcome ->
                withContext(publishContext + NonCancellable) {
                    if (fap.publish(adapter, revision, outcome, automatic = true)) {
                        ObdDiagnosticRecording.log(recording, "OBD_FAP_RESULT result=${outcome.diagnosticLabel}")
                    }
                }
            }
        }
        return true
    }

    internal suspend fun poll(
        port: ObdTransport,
        adapterVoltageEnabled: () -> Boolean = { true },
        disableAdapterVoltage: () -> Unit = {},
        stage: suspend (ObdLiveStage) -> Unit = {},
        onCapabilities: (Set<String>, Set<String>) -> Unit = { _, _ -> },
        onPid: (String, ObdPidReading) -> Unit = { _, _ -> },
        onRecordingChanged: () -> Unit = {},
        onEcuLive: suspend () -> Boolean = { false },
        clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
        publish: suspend (ObdDashboardReading?) -> Unit
    ) {
        val openingRecording = ObdDiagnosticRecording.sessionId
        val trace = openingRecording?.let { id ->
            ObdTrace { event -> ObdDiagnosticRecording.log(id, "OBD_SETUP $event") }
        }
        ObdProbe.withSession(port, trace, onLinked = { stage(ObdLiveStage.INITIALIZING) }) { identity ->
            stage(ObdLiveStage.CHECKING_ECU)
            try {
                val (supported, unsupported) = pidCapabilities(port, clockMs)
                val recordingId = ObdDiagnosticRecording.sessionId
                onCapabilities(supported.map { it.command }.toSet(), unsupported.map { it.command }.toSet())
                val commands = supported.joinToString(",") { it.command }
                if (supported.isEmpty()) {
                    ObdDiagnosticRecording.log(recordingId, "OBD_SUPPORTED commands=none identity=$identity")
                    publish(null)
                    return@withSession
                }
                val fast = supported.filter { it == Pid.RPM || it == Pid.MAP }
                val recordingFast = supported.filter { it == Pid.SPEED }
                val recordingSlow = supported.filter { it.recordingOnly && it != Pid.SPEED }
                val slow = supported.filterNot { it.recordingOnly || it in fast }
                var lastRecording: String? = null
                val lastSampleMs = mutableMapOf<String, Long>()
                val moduleVoltageSupported = Pid.VOLTAGE in supported
                var invalidVoltageReplies = 0
                var adapterVoltage: Float? = null
                var lastVoltageRequest = TimeSource.Monotonic.markNow() - 5.seconds
                var next = 0
                var nextRecordingSlow = 0
                val emptySample = ObdDashboardReading()
                var sample = emptySample
                var ecuResponded = false
                val onEcuPid: (String, ObdPidReading) -> Unit = { command, value ->
                    if (value.status == ObdPidStatus.OK) ecuResponded = true
                    onPid(command, value)
                }
                while (true) {
                    val recording = ObdDiagnosticRecording.sessionId
                    if (recording != lastRecording) {
                        lastRecording = recording
                        onRecordingChanged()
                        ObdDiagnosticRecording.log(recording, "OBD_SUPPORTED commands=$commands identity=$identity")
                    }
                    ecuResponded = false
                    for (pid in fast) sample = sample.read(port, pid, recording, lastSampleMs, onEcuPid, clockMs)
                    if (recording != null) {
                        for (pid in recordingFast) sample.read(port, pid, recording, lastSampleMs, onEcuPid, clockMs)
                        if (recordingSlow.isNotEmpty()) {
                            sample.read(port, recordingSlow[nextRecordingSlow], recording, lastSampleMs, onEcuPid, clockMs)
                            nextRecordingSlow = (nextRecordingSlow + 1) % recordingSlow.size
                        }
                    }
                    if (slow.isNotEmpty()) {
                        val pid = slow[next]
                        sample = sample.read(port, pid, recording, lastSampleMs, onEcuPid, clockMs)
                        if (pid == Pid.VOLTAGE) {
                            invalidVoltageReplies = if (sample.moduleVoltage == null) {
                                (invalidVoltageReplies + 1).coerceAtMost(2)
                            } else 0
                        }
                        next = (next + 1) % slow.size
                    }
                    val needsAdapterVoltage = invalidVoltageReplies >= 2 ||
                        (!moduleVoltageSupported && sample != emptySample)
                    val refreshVoltage = lastVoltageRequest.elapsedNow() >= 5.seconds
                    val displayed = if (needsAdapterVoltage) {
                        sample.copy(adapterVoltage = adapterVoltage)
                    } else sample
                    publish(displayed.takeUnless { it == emptySample })

                    if (ecuResponded && onEcuLive()) {
                        sample = emptySample
                        adapterVoltage = null
                        lastVoltageRequest = TimeSource.Monotonic.markNow() - 5.seconds
                        continue
                    }
                    if (needsAdapterVoltage && adapterVoltageEnabled() && refreshVoltage) {
                        lastVoltageRequest = TimeSource.Monotonic.markNow()
                        adapterVoltage = try {
                            measurePid(port, "ATRV", "V", recording, lastSampleMs, onPid, clockMs, decode = ObdHexDecoder::parseVoltage)
                                ?.toFloat()
                        } catch (failure: Exception) {
                            currentCoroutineContext().ensureActive()
                            disableAdapterVoltage()
                            throw failure
                        }
                        if (adapterVoltage == null) disableAdapterVoltage()
                        else publish(sample.copy(adapterVoltage = adapterVoltage))
                    }
                    delay(POLL_DELAY_MS)
                }
            } finally {
                // The UI can drop stale data while Bluetooth still owns the old session.
                if (currentCoroutineContext().isActive) {
                    stage(ObdLiveStage.UNAVAILABLE)
                    publish(null)
                }
            }
        }
    }

    private suspend fun pidCapabilities(port: ObdTransport, clockMs: () -> Long): Pair<List<Pid>, List<Pid>> {
        val masks = mutableListOf<Int>()
        val intervals = mutableMapOf<String, Long>()
        for ((page, command) in listOf("0100", "0120", "0140").withIndex()) {
            // An exchange without the ELM prompt leaves the stream unsafe for the next command.
            val timeout = if (page == 0) 8_000L else SECONDARY_PID_PAGE_TIMEOUT_MS
            val mask = measurePid(port, command, "bitmask", ObdDiagnosticRecording.sessionId, intervals,
                { _, _ -> }, clockMs, timeout) { raw -> ObdHexDecoder.supportedPidMask(raw, page * 32) }?.toInt()
                ?: break
            masks += mask
            if (!ObdHexDecoder.isPidSupported(mask, 32)) break
        }
        val advertised = Pid.entries.filter { pid ->
            val mask = masks.getOrNull((pid.id - 1) / 32)
            ObdHexDecoder.isPidSupported(mask, (pid.id - 1) % 32 + 1)
        }
        val refused = Pid.entries.filter { pid ->
            val page = (pid.id - 1) / 32
            pid !in advertised && (page < masks.size ||
                masks.lastOrNull()?.let { !ObdHexDecoder.isPidSupported(it, 32) } == true)
        }
        return advertised to refused
    }

    private suspend fun ObdDashboardReading.read(
        port: ObdTransport, pid: Pid, recording: String?, lastSampleMs: MutableMap<String, Long>,
        onPid: (String, ObdPidReading) -> Unit, clockMs: () -> Long
    ): ObdDashboardReading {
        val value = measurePid(port, pid.command, pid.unit, recording, lastSampleMs, onPid, clockMs) { raw ->
            fun bytes(count: Int) = ObdHexDecoder.extractHexBytes(raw, pid.id, count)
            fun byte() = bytes(1)?.first()
            fun word() = bytes(2)?.let { (it[0] shl 8) or it[1] }
            when (pid) {
                Pid.RPM -> ObdHexDecoder.decodeRpm(raw)
                Pid.COOLANT -> ObdHexDecoder.decodeCoolant(raw)
                Pid.LOAD -> ObdHexDecoder.decodeEngineLoad(raw)
                Pid.INTAKE -> byte()?.minus(40)
                Pid.OIL -> byte()?.takeIf { it > 0 }?.minus(40)
                Pid.THROTTLE -> byte()?.let { it * 100f / 255f }
                Pid.MAP, Pid.BAROMETRIC, Pid.SPEED -> byte()
                Pid.VOLTAGE -> word()?.let { it / 1_000f }?.takeIf { it in 0f..30f }
                Pid.FUEL_RATE -> word()?.let { it / 20.0 }
                Pid.MAF -> word()?.let { it / 100.0 }
            }
        }
        return when (pid) {
            Pid.RPM -> copy(rpm = value?.toInt())
            Pid.COOLANT -> copy(coolantC = value?.toInt())
            Pid.LOAD -> copy(loadPercent = value?.toFloat())
            Pid.INTAKE -> copy(intakeC = value?.toInt())
            Pid.OIL -> copy(oilC = value?.toInt())
            Pid.THROTTLE -> copy(throttlePercent = value?.toFloat())
            Pid.MAP -> copy(mapKpa = value?.toInt())
            Pid.BAROMETRIC -> copy(barometricKpa = value?.toInt())
            Pid.VOLTAGE -> copy(moduleVoltage = value?.toFloat())
            Pid.SPEED, Pid.FUEL_RATE, Pid.MAF -> this
        }
    }

    private suspend fun measurePid(
        port: ObdTransport, command: String, unit: String, recording: String?,
        lastSampleMs: MutableMap<String, Long>, onPid: (String, ObdPidReading) -> Unit,
        clockMs: () -> Long, timeoutMs: Long = PID_TIMEOUT_MS, decode: (String) -> Number?
    ): Number? {
        val started = clockMs()
        var partial = ""
        val capturePartial: ((String) -> Unit)? = if (recording != null) { reply -> partial = reply } else null
        val raw = try {
            ObdProbe.exchange(port, null, command, timeoutMs, capturePartial)
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            val now = clockMs()
            val gap = lastSampleMs.put(command, now)?.let { now - it }
            logPid(recording, command, partial, ObdPidReading(null, unit, now, now - started, gap, ObdPidStatus.INVALID_RESPONSE),
                failure.javaClass.simpleName)
            throw failure
        }
        val now = clockMs()
        val value = decode(raw)
        val gap = lastSampleMs.put(command, now)?.let { now - it }
        val status = when {
            value != null -> ObdPidStatus.OK
            raw.contains("NO DATA", ignoreCase = true) -> ObdPidStatus.NO_DATA
            else -> ObdPidStatus.INVALID_RESPONSE
        }
        val reading = ObdPidReading(value, unit, now, now - started, gap, status)
        onPid(command, reading)
        logPid(recording, command, raw, reading, status.name.lowercase(java.util.Locale.ROOT))
        return value
    }

    private fun logPid(recording: String?, command: String, raw: String, reading: ObdPidReading, result: String) {
        if (recording == null) return
        val encoded = java.util.Base64.getEncoder().encodeToString(raw.toByteArray(Charsets.US_ASCII))
        ObdDiagnosticRecording.log(recording,
            "OBD_PID pid=$command sampleElapsedMs=${reading.receivedAtMs} utc=${java.time.Instant.now()} " +
                "latencyMs=${reading.latencyMs} sampleGapMs=${reading.intervalMs ?: "--"} status=$result " +
                "value=${reading.value ?: "--"} unit=${reading.unit} rawBase64=$encoded")
    }

    private const val POLL_DELAY_MS = 250L
    private const val PID_TIMEOUT_MS = 1_250L
    private const val SECONDARY_PID_PAGE_TIMEOUT_MS = 3_000L
    private const val RETRY_DELAY_MS = 10_000L
    private const val MAX_RETRY_DELAY_MS = 30_000L
    private const val REVERSE_DEBOUNCE_MS = 1_500L
    private const val LOG_INTERVAL_MS = 2_000L
}

package com.ruben.launcherruby.hardware.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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
import kotlinx.coroutines.withTimeoutOrNull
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
    val speedKmh: Int? = null,
    val mapKpa: Int? = null,
    val barometricKpa: Int? = null,
    val coolantC: Int? = null,
    val intakeC: Int? = null,
    val oilC: Int? = null,
    val loadPercent: Float? = null,
    val throttlePercent: Float? = null,
    val fuelRailKpa: Int? = null,
    val mafGps: Double? = null,
    val moduleVoltage: Float? = null,
    val adapterVoltage: Float? = null
) {
    val hasEcuData: Boolean
        get() = rpm != null || speedKmh != null || mapKpa != null || barometricKpa != null || coolantC != null ||
            intakeC != null || oilC != null || loadPercent != null || throttlePercent != null ||
            fuelRailKpa != null || mafGps != null || moduleVoltage != null

    val boostBar: Float?
        get() {
            val map = mapKpa?.takeIf { it > 0 } ?: return null
            val barometric = barometricKpa?.takeIf { it > 0 } ?: return null
            return (map - barometric).coerceAtLeast(0) / 100f
        }
}

internal object ObdDashboardTelemetry {
    val RECORDING_PIDS: Set<String> = ObdMode01Pid.entries.filter { it.recordingOnly }.map { it.command }.toSet()
    private val LIVE_RECORDING_PIDS = ObdMode01Pid.entries
        .filter { it.recordingOnly && !it.scaleLimit }.map { it.command }.toSet()

    private var liveApp: Context? = null
    private var liveScope: CoroutineScope? = null
    private var liveSession: ObdDashboardSession? = null
    private var liveScaleReadFailures: ConcurrentHashMap<String, ConcurrentHashMap<Pair<String?, String>, Int>>? = null

    @Synchronized
    fun live(context: Context): ObdDashboardSession {
        val app = context.applicationContext
        liveSession?.takeIf { liveApp === app }?.let { return it }
        liveScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.mainImmediate)
        val prefs = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val power = JancarMcuEventMonitor.state
        val optionalReadFailures = ConcurrentHashMap<String, ConcurrentHashMap<Pair<String?, String>, Int>>()
        return ObdDashboardSession(
            scope,
            selectedAdapter(prefs),
            power,
            currentSelection = { configuredAdapter(prefs) }
        ) { saved, fap -> readings(app, saved, fap, power, optionalReadFailures.getOrPut(saved) { ConcurrentHashMap() }) }.also {
            liveApp = app
            liveScope = scope
            liveSession = it
            liveScaleReadFailures = optionalReadFailures
        }
    }

    @Synchronized
    fun hasConfiguredAdapter(prefs: SharedPreferences): Boolean = parseAdapter(configuredAdapter(prefs)) != null

    @Synchronized
    fun freshSpeedKmh(prefs: SharedPreferences, nowMs: Long): Double? =
        if (!hasConfiguredAdapter(prefs)) null
        else liveSession?.states?.value?.pids?.get(ObdMode01Pid.SPEED.command)
            ?.takeIf { it.status == ObdPidStatus.OK && nowMs - it.receivedAtMs in 0..2_000L }
            ?.value?.toDouble()

    // Pure-Kotlin equivalent of BluetoothAdapter.checkBluetoothAddress so JVM unit tests work without Android stubs.
    private val BLUETOOTH_ADDRESS = Regex("[0-9A-F]{2}(?::[0-9A-F]{2}){5}")

    internal fun parseAdapter(saved: String?): Pair<ObdConnectionKind, String>? {
        val text = saved ?: return null
        val separator = text.indexOf('|').takeIf { it > 0 } ?: return null
        val kind = ObdConnectionKind.entries.find { it.name == text.substring(0, separator) } ?: return null
        val address = text.substring(separator + 1)
        return if (BLUETOOTH_ADDRESS.matches(address)) kind to address else null
    }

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
        require(BLUETOOTH_ADDRESS.matches(address)) { "invalid OBD Bluetooth address" }
        val selected = "$kind|$address"
        if (prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null) != selected) {
            liveSession?.fap?.clear()
            liveScaleReadFailures?.clear()
        }
        prefs.edit().putString(Prefs.Key.OBD_DASHBOARD_ADAPTER, selected).apply()
    }

    @Synchronized
    fun forget(prefs: SharedPreferences) {
        liveSession?.fap?.clear()
        liveScaleReadFailures?.clear()
        prefs.edit().remove(Prefs.Key.OBD_DASHBOARD_ADAPTER).apply()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun <T> observe(
        readings: Flow<T?>,
        onReading: (T?) -> Unit,
        power: StateFlow<McuState>
    ) {
        var nextToken = 0L
        var terminalReading: T? = null
        var terminalToken: Pair<Long, Long>? = null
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
                    if (terminalToken?.second == state.second && terminalReading != null) {
                        onReading(terminalReading)
                    }
                    emit(state.second)
                }
            }
            .distinctUntilChanged()
            .map { revision -> if (revision != null) ++nextToken to revision else null }
            .onEach { token ->
                currentToken.value = token
                terminalReading = null
                terminalToken = null
                onReading(null)
            }
            .collectLatest { token ->
                if (token == null) return@collectLatest
                var completedNormally = false
                var lastReading: T? = null
                try {
                    readings.collect { reading ->
                        val state = power.value
                        if (currentToken.value == token && state.powerAwake && state.powerRevision == token.second) {
                            lastReading = reading
                            if (!state.reverseActive) onReading(reading)
                        }
                    }
                    completedNormally = true
                    terminalReading = lastReading
                    terminalToken = token
                } finally {
                    // Preserve the terminal ObdLiveFailure when retries exhaust naturally while awake.
                    if (!completedNormally) onReading(null)
                }
            }
    }

    @SuppressLint("MissingPermission")
    internal fun readings(
        context: Context,
        saved: String,
        fap: C4FapState,
        power: StateFlow<McuState> = JancarMcuEventMonitor.state,
        optionalReadFailures: MutableMap<Pair<String?, String>, Int>,
        adapterProvider: () -> BluetoothAdapter? = { ObdDiscovery(context).adapter },
        ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = DispatcherProvider.io,
        logObd: (String) -> Unit = { CanBusDiagnosticLogger.logObd(it) }
    ): Flow<ObdLiveState?> {
        return flow<ObdLiveState?> {
            var adapterVoltageEnabled = true
            val (kind, address) = parseAdapter(saved) ?: run {
                emit(ObdLiveState.unavailable)
                return@flow
            }

            fun logConnection(result: String, detail: String? = null) {
                val suffix = detail?.let { " detail=$it" } ?: ""
                val details = "OBD_CONNECTION transport=$kind result=$result$suffix sampleElapsedMs=${SystemClock.elapsedRealtime()}"
                ObdDiagnosticRecording.log(ObdDiagnosticRecording.acceptingSessionId, details)
                logObd(details)
            }

            var failedAttempts = 0
            while (currentCoroutineContext().isActive) {
                val hadAdapterVoltage = adapterVoltageEnabled
                var recoveringFap = false
                var attemptAdapter: BluetoothAdapter? = null
                var disabledAdapter: BluetoothAdapter? = null
                val unsupportedPids = linkedMapOf<String, ObdPidReading?>()

                suspend fun reportFailure(
                    failure: ObdLiveFailure,
                    pids: Map<String, ObdPidReading?> = emptyMap(),
                    detail: String? = null
                ) {
                    if (failure != ObdLiveFailure.PERMISSION && disabledAdapter == null) {
                        disabledAdapter = attemptAdapter?.takeIf { adapter ->
                            runCatching { !adapter.isEnabled }.getOrDefault(false)
                        }
                    }
                    val reason = if (disabledAdapter != null) ObdLiveFailure.BLUETOOTH_DISABLED else failure
                    logConnection(reason.name, detail)
                    emit(ObdLiveState(ObdLiveStage.UNAVAILABLE, pids = pids, failure = reason))
                }

                try {
                    val adapter = adapterProvider()
                    attemptAdapter = adapter
                    if (adapter == null) {
                        reportFailure(ObdLiveFailure.BLUETOOTH_UNAVAILABLE)
                    } else if (!adapter.isEnabled) {
                        disabledAdapter = adapter
                        reportFailure(ObdLiveFailure.BLUETOOTH_DISABLED)
                    } else {
                        emit(ObdLiveState(ObdLiveStage.CONNECTING))
                        val device = adapter.getRemoteDevice(address)
                        val port = when (kind) {
                            ObdConnectionKind.CLASSIC -> ClassicObdTransport(device, adapter)
                            ObdConnectionKind.BLE -> BleObdTransport(context, device)
                        }
                        var loggedAt = SystemClock.elapsedRealtime() - LOG_INTERVAL_MS
                        ObdDiagnosticRecording.log(ObdDiagnosticRecording.acceptingSessionId, "OBD_ADAPTER transport=$kind")
                        val pids = linkedMapOf<String, ObdPidReading?>()
                        val awaiting = linkedSetOf<String>()
                        val supportedPids = linkedSetOf<String>()
                        poll(
                            port, { adapterVoltageEnabled }, { adapterVoltageEnabled = false },
                            optionalReadFailures = optionalReadFailures,
                            powerRevision = power.value.powerRevision,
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
                                readPendingFap(port, saved, fap, power) {
                                    recoveringFap = true
                                    pids.clear()
                                    pids.putAll(unsupportedPids)
                                    awaiting.addAll(supportedPids)
                                    emit(ObdLiveState(ObdLiveStage.READING_FAP))
                                }.also { recoveringFap = false }
                            },
                            clockMs = SystemClock::elapsedRealtime
                        ) { sample ->
                            if (sample != null) failedAttempts = 0
                            val now = SystemClock.elapsedRealtime()
                            val live = sample?.hasEcuData == true ||
                                (ObdDiagnosticRecording.acceptingSessionId != null && pids.any { (command, value) ->
                                    command in LIVE_RECORDING_PIDS && value?.status == ObdPidStatus.OK &&
                                        now - value.receivedAtMs in 0..2_000L
                                })
                            emit(ObdLiveState(if (live) ObdLiveStage.LIVE else ObdLiveStage.UNAVAILABLE,
                                sample, pids.toMap(), awaiting.toSet()))
                            if (sample != null && now - loggedAt >= LOG_INTERVAL_MS) {
                                loggedAt = now
                                logObd("LIVE $sample")
                            }
                        }
                        reportFailure(ObdLiveFailure.ECU_UNAVAILABLE, unsupportedPids.toMap())
                    }
                } catch (interrupted: FapInterrupted) {
                    logConnection("FAP_INTERRUPTED")
                    power.first { it.powerAwake && !it.reverseActive }
                    if (!interrupted.retryImmediately) delay(AUTO_CONNECT_RETRY_MS)
                    continue
                } catch (failure: OptionalPidFailure) {
                    reportFailure(failure.reason, unsupportedPids.toMap(), detail = "optional_pid")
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
                if ((recoveringFap && fap.current()?.result is C4FapResult.Success) || (hadAdapterVoltage && !adapterVoltageEnabled)) continue
                failedAttempts = (failedAttempts + 1).coerceAtMost(AUTO_CONNECT_QUICK_ATTEMPTS)
                val retryMs = if (failedAttempts < AUTO_CONNECT_QUICK_ATTEMPTS) AUTO_CONNECT_RETRY_MS else AUTO_CONNECT_SLOW_RETRY_MS
                val waitingForBluetooth = disabledAdapter
                if (waitingForBluetooth == null) {
                    delay(retryMs)
                } else if (awaitBluetoothEnabled(context, waitingForBluetooth, retryMs)) {
                    failedAttempts = 0
                    delay(BLUETOOTH_SETTLE_DELAY_MS)
                }
            }
        }.flowOn(ioDispatcher).conflate()
    }

    @SuppressLint("MissingPermission")
    internal suspend fun awaitBluetoothEnabled(context: Context, adapter: BluetoothAdapter, retryMs: Long): Boolean =
        withTimeoutOrNull(retryMs) {
            val appContext = context.applicationContext
            callbackFlow {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED &&
                            intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR) == BluetoothAdapter.STATE_ON
                        ) trySend(Unit)
                    }
                }
                val registered = runCatching {
                    ContextCompat.registerReceiver(appContext, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                        ContextCompat.RECEIVER_EXPORTED)
                }.isSuccess
                trySend(Unit)
                awaitClose { if (registered) runCatching { appContext.unregisterReceiver(receiver) } }
            }.first { runCatching { adapter.isEnabled }.getOrDefault(false) }
            true
        } ?: false

    private class FapInterrupted(val retryImmediately: Boolean = false) : IOException("FAP interrupted by vehicle state")
    internal class ManualReadBlocked : IOException("Vehicle started moving before manual FAP read")
    private class OptionalPidFailure(val reason: ObdLiveFailure, cause: Exception) :
        IOException("Optional PID query failed", cause)

    internal suspend fun readPendingFap(
        port: ObdTransport,
        adapter: String,
        fap: C4FapState,
        power: StateFlow<McuState> = JancarMcuEventMonitor.state,
        publishContext: kotlin.coroutines.CoroutineContext = DispatcherProvider.mainImmediate,
        clockMs: () -> Long = SystemClock::elapsedRealtime,
        onStart: suspend () -> Unit
    ): Boolean {
        val revision = power.value.powerRevision
        val manual = fap.takeRequest(adapter, revision)
        // A manual request can wait behind several PID exchanges after the user taps the button.
        if (manual != null && DrivingActionSignals.currentState(clockMs()) == DrivingState.MOVING) {
            manual.done.complete(Result.failure(ManualReadBlocked()))
            return false
        }
        if (manual == null && !fap.canReadAutomatically(adapter, revision)) return false
        val recording = ObdDiagnosticRecording.acceptingSessionId
        val trace = manual?.trace ?: recording?.let { id ->
            ObdTrace { event -> ObdDiagnosticRecording.log(id, "OBD_FAP $event") }
        }
        var result: C4FapResult? = null
        var requestFailure: Exception? = null
        try {
            onStart()
            if (recording != null) {
                ObdDiagnosticRecording.log(recording, "OBD_STATE stage=READING_FAP sampleElapsedMs=${clockMs()}")
            }
            supervisorScope {
                val interrupted = async(start = CoroutineStart.UNDISPATCHED) {
                    power.first { !it.powerAwake || it.reverseActive || it.powerRevision != revision }
                }
                val exchange = async(start = CoroutineStart.LAZY) {
                    ObdProbe.readC4FapOnTransport(port, trace, manual = manual != null) { result = it }
                }
                try {
                    select<Unit> {
                        interrupted.onAwait { throw FapInterrupted() }
                        manual?.done?.onJoin {
                            val current = power.value
                            throw FapInterrupted(retryImmediately = current.powerAwake && !current.reverseActive)
                        }
                        exchange.onAwait { }
                    }
                } finally {
                    interrupted.cancel()
                    exchange.cancel()
                }
            }
        } catch (interrupted: FapInterrupted) {
            requestFailure = interrupted
            result = null
            throw interrupted
        } catch (failure: Exception) {
            if (!currentCoroutineContext().isActive) {
                result = null
                throw failure
            }
            requestFailure = failure
            if (result !is C4FapResult.Success && result != C4FapResult.Unvalidated) {
                result = if (failure is TimeoutCancellationException || failure is ObdWriteTimeoutException) {
                    C4FapResult.TimedOut
                } else C4FapResult.Unavailable
            }
            throw failure
        } finally {
            try {
                val completedAtMs = if (result != null && recording != null) runCatching { clockMs() }.getOrNull() else null
                result?.let { outcome ->
                    withContext(publishContext + NonCancellable) {
                        if (manual != null && !manual.done.isActive) return@withContext
                        val accepted = fap.publish(adapter, revision, outcome, automatic = manual == null,
                            trace = manual?.trace)
                        if (accepted && recording != null) {
                            val suffix = completedAtMs?.let { " sampleElapsedMs=$it" }.orEmpty()
                            ObdDiagnosticRecording.log(recording, "OBD_FAP_RESULT result=${outcome.diagnosticLabel}$suffix")
                        }
                        if (accepted && manual != null) {
                            manual.trace.event("FAP_RESULT result=${outcome.diagnosticLabel}")
                            if (requestFailure == null) manual.done.complete(Result.success(Unit))
                        }
                    }
                }
            } finally {
                if (manual != null && manual.done.isActive) {
                    manual.done.complete(Result.failure(requestFailure ?: IOException("FAP session ended before publishing")))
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
        optionalReadFailures: MutableMap<Pair<String?, String>, Int> = mutableMapOf(),
        powerRevision: Long = 0L,
        publish: suspend (ObdDashboardReading?) -> Unit
    ) {
        val openingRecording = ObdDiagnosticRecording.acceptingSessionId
        val trace = openingRecording?.let { id ->
            ObdTrace { event -> ObdDiagnosticRecording.log(id, "OBD_SETUP $event") }
        }
        ObdProbe.withSession(port, trace, onLinked = { stage(ObdLiveStage.INITIALIZING) }) { identity ->
            stage(ObdLiveStage.CHECKING_ECU)
            try {
                val (supported, unsupported, hasExtendedPage) = pidCapabilities(port, clockMs)
                val recordingId = ObdDiagnosticRecording.acceptingSessionId
                onCapabilities(supported.map { it.command }.toSet(), unsupported.map { it.command }.toSet())
                val commands = supported.joinToString(",") { it.command }
                if (!hasExtendedPage && supported.all { it.scaleLimit }) {
                    ObdDiagnosticRecording.log(recordingId, "OBD_SUPPORTED commands=${commands.ifEmpty { "none" }} identity=$identity")
                    publish(null)
                    return@withSession
                }
                val fast = supported.filter {
                    it == ObdMode01Pid.RPM || it == ObdMode01Pid.MAP || it == ObdMode01Pid.SPEED
                }
                val scaleLimits = supported.filter { it.scaleLimit }
                val allDiagnosticOnce = supported.filter { it.sessionOnce }
                val diagnosticOnce = allDiagnosticOnce.toMutableList()
                val pendingDiagnosticOnce = allDiagnosticOnce.toMutableSet()
                var nextDiagnosticProbeAtMs = 0L
                val idleScope = "power:$powerRevision"
                val recordingSlow = supported.filter {
                    (it.recordingOnly || it == ObdMode01Pid.MAF) && !it.scaleLimit
                }
                val hasCaptureWork = scaleLimits.isNotEmpty()
                val allSlow = supported.filterNot { it.recordingOnly || it.sessionOnce || it in fast }
                val activeSlow = allSlow.toMutableList()
                val invalidSlowCounts = mutableMapOf<ObdMode01Pid, Int>()
                val retrySlowAt = mutableMapOf<ObdMode01Pid, Long>()
                var lastRecording: String? = null
                var extendedPageRecording: String? = null
                val lastSampleMs = mutableMapOf<String, Long>()
                val moduleVoltageSupported = ObdMode01Pid.VOLTAGE in supported
                var adapterVoltage: Float? = null
                var lastVoltageRequest = TimeSource.Monotonic.markNow() - 5.seconds
                var next = 0
                var nextRecordingSlow = 0
                val emptySample = ObdDashboardReading()
                var sample = emptySample
                var ecuResponded = false
                val scaleMaximums = mutableMapOf<ObdMode01Pid, Double>()
                val skippedOptionalKeys = mutableSetOf<Pair<String?, String>>()
                val onEcuPid: (String, ObdPidReading) -> Unit = { command, value ->
                    if (value.status == ObdPidStatus.OK) ecuResponded = true
                    val pid = ObdMode01Pid.fromCommand(command)
                    when (pid) {
                        ObdMode01Pid.MAP_MAX -> value.value?.toDouble()?.takeIf { it > 0 }?.let { scaleMaximums[ObdMode01Pid.MAP] = it }
                            ?: scaleMaximums.remove(ObdMode01Pid.MAP)
                        ObdMode01Pid.MAF_MAX -> value.value?.toDouble()?.takeIf { it > 0 }?.let { scaleMaximums[ObdMode01Pid.MAF] = it }
                            ?: scaleMaximums.remove(ObdMode01Pid.MAF)
                        ObdMode01Pid.MAP, ObdMode01Pid.MAF -> {
                            val activeRecording = ObdDiagnosticRecording.acceptingSessionId
                            val maximum = scaleMaximums[pid]
                            val standard = value.value?.toDouble()
                            if (activeRecording != null && activeRecording == lastRecording &&
                                maximum != null && value.status == ObdPidStatus.OK && standard != null) {
                                val variable = pid.variableScale(standard, maximum)
                                ObdDiagnosticRecording.log(activeRecording,
                                    "OBD_SCALE pid=$command sampleElapsedMs=${value.receivedAtMs} " +
                                        "standard=$standard variableCandidate=${variable ?: "--"} " +
                                        "maximum=$maximum sameEcu=unverified unit=${value.unit}")
                            }
                        }
                        else -> Unit
                    }
                    onPid(command, value)
                }
                suspend fun readOptional(command: String, recording: String?, exchange: suspend () -> Unit): Boolean {
                    if (ObdDiagnosticRecording.acceptingSessionId != recording) return false
                    val key = (recording ?: idleScope) to command
                    val failures = optionalReadFailures[key] ?: 0
                    if (failures >= OPTIONAL_LINK_FAILURE_LIMIT) {
                        if (skippedOptionalKeys.add(key)) {
                            val tag = if (ObdMode01Pid.fromCommand(command)?.scaleLimit == true) {
                                "OBD_SCALE_LIMIT_SKIPPED"
                            } else "OBD_PID_SKIPPED"
                            ObdDiagnosticRecording.log(recording, "$tag pid=$command reason=previous_failure")
                        }
                        return false
                    }
                    try {
                        exchange()
                        optionalReadFailures.remove(key)
                        skippedOptionalKeys.remove(key)
                        return true
                    } catch (failure: Exception) {
                        currentCoroutineContext().ensureActive()
                        val stillAccepting = ObdDiagnosticRecording.acceptingSessionId == recording
                        when (failure) {
                            is TimeoutCancellationException, is ObdWriteTimeoutException -> {
                                if (stillAccepting) {
                                    // MAF allows one reconnect retry; rail pressure uses 2 -> 1 -> 3 (one 30s retry total).
                                    optionalReadFailures[key] = when {
                                        recording != null && command == ObdMode01Pid.MAF.command -> failures + 1
                                        command == ObdMode01Pid.FUEL_RAIL_PRESSURE.command && failures > 0 ->
                                            OPTIONAL_LINK_FAILURE_LIMIT + 1
                                        else -> OPTIONAL_LINK_FAILURE_LIMIT
                                    }
                                }
                                throw OptionalPidFailure(ObdLiveFailure.ADAPTER_TIMEOUT, failure)
                            }
                            is IOException -> {
                                if (stillAccepting) {
                                    val nextFailures = if (command == ObdMode01Pid.FUEL_RAIL_PRESSURE.command && failures == 1) {
                                        OPTIONAL_LINK_FAILURE_LIMIT + 1
                                    } else failures + 1
                                    optionalReadFailures[key] = nextFailures
                                    if (nextFailures >= OPTIONAL_LINK_FAILURE_LIMIT) {
                                        throw OptionalPidFailure(ObdLiveFailure.TRANSPORT, failure)
                                    }
                                }
                            }
                        }
                        throw failure
                    }
                }
                suspend fun readOptionalPid(pid: ObdMode01Pid, recording: String?): Number? {
                    val alreadySkipped = ((recording ?: idleScope) to pid.command) in skippedOptionalKeys
                    var value: Number? = null
                    val read = readOptional(pid.command, recording) {
                        value = readPid(port, pid, recording, lastSampleMs, onEcuPid, clockMs)
                    }
                    if (!read && !alreadySkipped && ObdDiagnosticRecording.acceptingSessionId == recording) {
                        onPid(pid.command, ObdPidReading(null, pid.unit, clockMs(), 0, null, ObdPidStatus.INVALID_RESPONSE))
                    }
                    return value
                }
                optionalReadFailures.keys.removeAll { it.first != idleScope && it.first != recordingId }
                skippedOptionalKeys.removeAll { it.first != idleScope && it.first != recordingId }
                while (true) {
                    val recording = ObdDiagnosticRecording.acceptingSessionId
                    if (recording != lastRecording) {
                        lastRecording = recording
                        onRecordingChanged()
                        scaleMaximums.clear()
                        optionalReadFailures.keys.removeAll { it.first != idleScope && it.first != recording }
                        skippedOptionalKeys.removeAll { it.first != idleScope && it.first != recording }
                        if (ObdMode01Pid.MAF in allSlow) {
                            if (recording != null) activeSlow.remove(ObdMode01Pid.MAF)
                            else if (ObdMode01Pid.MAF !in activeSlow) activeSlow.add(ObdMode01Pid.MAF)
                            next = if (activeSlow.isEmpty()) 0 else next % activeSlow.size
                        }
                        if (recording != null) {
                            diagnosticOnce.clear()
                            diagnosticOnce.addAll(allDiagnosticOnce)
                            pendingDiagnosticOnce.addAll(allDiagnosticOnce)
                        }
                        ObdDiagnosticRecording.log(recording, "OBD_SUPPORTED commands=$commands identity=$identity")
                        if (recording != null) {
                            if (hasExtendedPage && extendedPageRecording != recording) {
                                extendedPageRecording = recording
                                var extendedMask: Int? = null
                                readOptional("0160", recording) {
                                    val mask = measurePid(port, "0160", "bitmask", recording, lastSampleMs,
                                        { _, _ -> }, clockMs, SECONDARY_PID_PAGE_TIMEOUT_MS) { raw ->
                                        ObdHexDecoder.supportedPidMask(raw, 0x60)
                                    }?.toInt()
                                    if (mask != null) {
                                        extendedMask = mask
                                        val extended = (1..32).filter { ObdHexDecoder.isPidSupported(mask, it) }
                                            .joinToString(",") { "01" + (0x60 + it).toString(16).uppercase(Locale.ROOT) }
                                        ObdDiagnosticRecording.log(recording, "OBD_EXTENDED_SUPPORTED commands=${extended.ifEmpty { "none" }}")
                                    }
                                }
                                // Probe SAE DPF PIDs outside 0160's readOptional so their failures never poison 0160.
                                val mask = extendedMask
                                if (mask != null) {
                                    for ((pid, payloadBytes) in DPF_PID_PAYLOADS) {
                                        if (!ObdHexDecoder.isPidSupported(mask, pid - 0x60)) continue
                                        val cmd = "01" + pid.toString(16).uppercase(Locale.ROOT)
                                        readOptional(cmd, recording) {
                                            measurePid(port, cmd, "raw", recording, lastSampleMs, { _, _ -> }, clockMs,
                                                hasRawPayload = { ObdHexDecoder.extractHexBytes(it, pid, payloadBytes) != null }
                                            ) { null }
                                        }
                                    }
                                }
                            }
                            for (pid in scaleLimits) readOptionalPid(pid, recording)
                        }
                    }
                    ecuResponded = false
                    for (pid in fast) sample = sample.read(port, pid, recording, lastSampleMs, onEcuPid, clockMs)
                    if (recording != null && ObdDiagnosticRecording.acceptingSessionId == recording) {
                        if (recordingSlow.isNotEmpty()) {
                            val pid = recordingSlow[nextRecordingSlow]
                            if (pid == ObdMode01Pid.MAF) {
                                val maf = readOptionalPid(pid, recording)
                                if (ObdDiagnosticRecording.acceptingSessionId == recording) {
                                    sample = sample.copy(mafGps = maf?.toDouble())
                                }
                            } else readPid(port, pid, recording, lastSampleMs, onEcuPid, clockMs)
                            nextRecordingSlow = (nextRecordingSlow + 1) % recordingSlow.size
                        }
                    }
                    val nowMs = clockMs()
                    retrySlowAt.entries.removeAll { (pid, retryAt) ->
                        if (nowMs < retryAt) false else {
                            if (pid == ObdMode01Pid.FUEL_RAIL_PRESSURE) {
                                // Demote a first failure (2 -> 1) so rail pressure gets at most one 30s retry.
                                val key = (recording ?: idleScope) to pid.command
                                if (optionalReadFailures[key] == OPTIONAL_LINK_FAILURE_LIMIT) {
                                    optionalReadFailures[key] = OPTIONAL_LINK_FAILURE_LIMIT - 1
                                    skippedOptionalKeys.remove(key)
                                }
                            }
                            activeSlow.add(pid)
                            true
                        }
                    }
                    if (activeSlow.isNotEmpty()) {
                        val pid = activeSlow[next]
                        when (pid) {
                            ObdMode01Pid.MAF, ObdMode01Pid.FUEL_RAIL_PRESSURE -> {
                                val value = readOptionalPid(pid, recording)
                                if (ObdDiagnosticRecording.acceptingSessionId == recording) {
                                    sample = if (pid == ObdMode01Pid.MAF) sample.copy(mafGps = value?.toDouble())
                                    else sample.copy(fuelRailKpa = value?.toInt())
                                }
                            }
                            else -> sample = sample.read(port, pid, recording, lastSampleMs, onEcuPid, clockMs)
                        }
                        val railKey = (recording ?: idleScope) to pid.command
                        val railLinkFailures = if (pid == ObdMode01Pid.FUEL_RAIL_PRESSURE) optionalReadFailures[railKey] ?: 0 else 0
                        if (railLinkFailures >= OPTIONAL_LINK_FAILURE_LIMIT) {
                            activeSlow.removeAt(next)
                            if (railLinkFailures == OPTIONAL_LINK_FAILURE_LIMIT) {
                                retrySlowAt[pid] = clockMs() + OPTIONAL_RECHECK_MS
                            }
                        } else {
                            val shouldBackOff = when (pid) {
                                ObdMode01Pid.VOLTAGE -> sample.moduleVoltage == null
                                ObdMode01Pid.OIL -> sample.oilC == null
                                ObdMode01Pid.FUEL_RAIL_PRESSURE -> sample.fuelRailKpa == null
                                else -> false
                            }
                            if (shouldBackOff) {
                                val count = (invalidSlowCounts[pid] ?: 0) + 1
                                invalidSlowCounts[pid] = count
                                if (count >= OPTIONAL_INVALID_LIMIT) {
                                    activeSlow.removeAt(next)
                                    retrySlowAt[pid] = clockMs() + OPTIONAL_RECHECK_MS
                                    ObdDiagnosticRecording.log(recording, "OBD_PID_SKIPPED pid=${pid.command} reason=repeated_invalid retryMs=$OPTIONAL_RECHECK_MS")
                                } else next++
                            } else {
                                invalidSlowCounts.remove(pid)
                                if (pid == ObdMode01Pid.VOLTAGE) {
                                    adapterVoltage = null
                                    lastVoltageRequest = TimeSource.Monotonic.markNow() - 5.seconds
                                }
                                next++
                            }
                        }
                        next = if (activeSlow.isEmpty()) 0 else next % activeSlow.size
                    }
                    val needsAdapterVoltage = (invalidSlowCounts[ObdMode01Pid.VOLTAGE] ?: 0) >= 2 ||
                        (!moduleVoltageSupported && sample != emptySample)
                    val hasRecurringWork = fast.isNotEmpty() || activeSlow.isNotEmpty() ||
                        (recording != null && recordingSlow.isNotEmpty()) ||
                        (needsAdapterVoltage && adapterVoltageEnabled())
                    val displayed = if (needsAdapterVoltage) {
                        sample.copy(adapterVoltage = adapterVoltage)
                    } else sample
                    if (displayed != emptySample || hasRecurringWork) {
                        publish(displayed.takeUnless { it == emptySample })
                    }

                    if (ecuResponded && onEcuLive()) {
                        sample = emptySample
                        lastRecording = null
                        diagnosticOnce.clear()
                        diagnosticOnce.addAll(allDiagnosticOnce)
                        pendingDiagnosticOnce.addAll(allDiagnosticOnce)
                        activeSlow.clear()
                        activeSlow.addAll(allSlow)
                        invalidSlowCounts.clear()
                        retrySlowAt.clear()
                        next = 0
                        adapterVoltage = null
                        lastVoltageRequest = TimeSource.Monotonic.markNow() - 5.seconds
                        continue
                    }
                    if (!hasRecurringWork && diagnosticOnce.isEmpty() && pendingDiagnosticOnce.isNotEmpty() && nowMs >= nextDiagnosticProbeAtMs) {
                        diagnosticOnce.addAll(pendingDiagnosticOnce)
                    }
                    if (diagnosticOnce.isNotEmpty()) nextDiagnosticProbeAtMs = nowMs + OPTIONAL_RECHECK_MS
                    while (diagnosticOnce.isNotEmpty() && ObdDiagnosticRecording.acceptingSessionId == recording) {
                        val pid = diagnosticOnce.removeAt(0)
                        if (readOptionalPid(pid, recording) != null) pendingDiagnosticOnce.remove(pid)
                    }
                    if (displayed == emptySample && !hasRecurringWork) publish(null)
                    if (needsAdapterVoltage && adapterVoltageEnabled() && lastVoltageRequest.elapsedNow() >= 5.seconds) {
                        lastVoltageRequest = TimeSource.Monotonic.markNow()
                        adapterVoltage = try {
                            measurePid(port, "ATRV", "V", recording, lastSampleMs, onPid, clockMs, decode = ObdHexDecoder::parseVoltage)
                                ?.toFloat()
                        } catch (failure: Exception) {
                            currentCoroutineContext().ensureActive()
                            if (failure is TimeoutCancellationException || failure is ObdWriteTimeoutException) {
                                disableAdapterVoltage()
                            }
                            throw failure
                        }
                        if (adapterVoltage == null) disableAdapterVoltage()
                        else publish(sample.copy(adapterVoltage = adapterVoltage))
                    }
                    if (!hasRecurringWork && retrySlowAt.isEmpty() && !hasExtendedPage && allDiagnosticOnce.isEmpty()) {
                        return@withSession
                    }
                    val nextRetryAt = listOfNotNull(
                        retrySlowAt.values.minOrNull(),
                        nextDiagnosticProbeAtMs.takeIf { !hasRecurringWork && pendingDiagnosticOnce.isNotEmpty() }
                    ).minOrNull()
                    val delayMs = if (hasRecurringWork || hasExtendedPage || (recording != null && hasCaptureWork)) POLL_DELAY_MS
                    else ((nextRetryAt ?: (nowMs + OPTIONAL_RECHECK_MS)) - clockMs()).coerceAtLeast(POLL_DELAY_MS)
                    delay(delayMs)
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

    private data class PidCapabilities(
        val supported: List<ObdMode01Pid>, val unsupported: List<ObdMode01Pid>, val hasExtendedPage: Boolean
    )

    private suspend fun pidCapabilities(port: ObdTransport, clockMs: () -> Long): PidCapabilities {
        val masks = mutableListOf<Int>()
        val intervals = mutableMapOf<String, Long>()
        val pages = listOf("0100", "0120", "0140")
        for ((page, command) in pages.withIndex()) {
            // An exchange without the ELM prompt leaves the stream unsafe for the next command.
            val timeout = if (page == 0) 8_000L else SECONDARY_PID_PAGE_TIMEOUT_MS
            val mask = measurePid(port, command, "bitmask", ObdDiagnosticRecording.acceptingSessionId, intervals,
                { _, _ -> }, clockMs, timeout) { raw -> ObdHexDecoder.supportedPidMask(raw, page * 32) }?.toInt()
                ?: break
            masks += mask
            if (!ObdHexDecoder.isPidSupported(mask, 32)) break
        }
        val (advertised, remaining) = ObdMode01Pid.entries.partition { pid ->
            val mask = masks.getOrNull((pid.id - 1) / 32)
            ObdHexDecoder.isPidSupported(mask, (pid.id - 1) % 32 + 1)
        }
        val lastClosed = masks.lastOrNull()?.let { !ObdHexDecoder.isPidSupported(it, 32) } == true
        val refused = remaining.filter { pid ->
            (pid.id - 1) / 32 < masks.size || lastClosed
        }
        return PidCapabilities(advertised, refused, ObdHexDecoder.isPidSupported(masks.getOrNull(2), 32))
    }

    private suspend fun readPid(
        port: ObdTransport, pid: ObdMode01Pid, recording: String?, lastSampleMs: MutableMap<String, Long>,
        onPid: (String, ObdPidReading) -> Unit, clockMs: () -> Long
    ): Number? = measurePid(port, pid.command, pid.unit, recording, lastSampleMs, onPid, clockMs,
        validate = pid::liveValue, decode = pid::decode)

    private suspend fun ObdDashboardReading.read(
        port: ObdTransport, pid: ObdMode01Pid, recording: String?, lastSampleMs: MutableMap<String, Long>,
        onPid: (String, ObdPidReading) -> Unit, clockMs: () -> Long
    ): ObdDashboardReading {
        val value = readPid(port, pid, recording, lastSampleMs, onPid, clockMs)
        return when (pid) {
            ObdMode01Pid.RPM -> copy(rpm = value?.toInt())
            ObdMode01Pid.SPEED -> copy(speedKmh = value?.toInt())
            ObdMode01Pid.COOLANT -> copy(coolantC = value?.toInt())
            ObdMode01Pid.LOAD -> copy(loadPercent = value?.toFloat())
            ObdMode01Pid.INTAKE -> copy(intakeC = value?.toInt())
            ObdMode01Pid.OIL -> copy(oilC = value?.toInt())
            ObdMode01Pid.THROTTLE -> copy(throttlePercent = value?.toFloat())
            ObdMode01Pid.MAP -> copy(mapKpa = value?.toInt())
            ObdMode01Pid.BAROMETRIC -> copy(barometricKpa = value?.toInt())
            ObdMode01Pid.VOLTAGE -> copy(moduleVoltage = value?.toFloat())
            ObdMode01Pid.FUEL_RATE, ObdMode01Pid.MAF, ObdMode01Pid.FUEL_RAIL_PRESSURE,
            ObdMode01Pid.MAP_MAX, ObdMode01Pid.MAF_MAX,
            ObdMode01Pid.MIL_STATUS, ObdMode01Pid.MIL_DISTANCE -> this
        }
    }

    private suspend fun measurePid(
        port: ObdTransport, command: String, unit: String, recording: String?,
        lastSampleMs: MutableMap<String, Long>, onPid: (String, ObdPidReading) -> Unit,
        clockMs: () -> Long, timeoutMs: Long = PID_TIMEOUT_MS,
        validate: (Number?) -> Number? = { it }, hasRawPayload: (String) -> Boolean = { false },
        decode: (String) -> Number?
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
        val decoded = decode(raw)
        val value = validate(decoded)
        val gap = lastSampleMs.put(command, now)?.let { now - it }
        val status = when {
            value != null || hasRawPayload(raw) -> ObdPidStatus.OK
            decoded == null && raw.contains("NO DATA", ignoreCase = true) -> ObdPidStatus.NO_DATA
            else -> ObdPidStatus.INVALID_RESPONSE
        }
        val milOn = if (command == ObdMode01Pid.MIL_STATUS.command && value != null) {
            ObdHexDecoder.decodeMilOn(raw)
        } else null
        val reading = ObdPidReading(value, unit, now, now - started, gap, status, milOn)
        onPid(command, reading)
        logPid(recording, command, raw, reading, status.name.lowercase(Locale.ROOT),
            decoded.takeIf { value == null })
        if (recording != null && milOn != null) {
            ObdDiagnosticRecording.log(recording, "OBD_MIL milOn=$milOn dtcCount=$value sampleElapsedMs=$now")
        }
        return value
    }

    private fun logPid(
        recording: String?, command: String, raw: String, reading: ObdPidReading, result: String,
        rejectedValue: Number? = null
    ) {
        if (recording == null) return
        val encoded = java.util.Base64.getEncoder().encodeToString(raw.toByteArray(Charsets.US_ASCII))
        ObdDiagnosticRecording.log(recording,
            "OBD_PID pid=$command sampleElapsedMs=${reading.receivedAtMs} utc=${java.time.Instant.now()} " +
                "latencyMs=${reading.latencyMs} sampleGapMs=${reading.intervalMs ?: "--"} status=$result " +
                "value=${reading.value ?: "--"} unit=${reading.unit} rawBase64=$encoded" +
                (rejectedValue?.let { " decodedValue=$it" } ?: ""))
    }

    private const val POLL_DELAY_MS = 250L
    private const val PID_TIMEOUT_MS = 1_250L
    private const val OPTIONAL_LINK_FAILURE_LIMIT = 2
    private const val OPTIONAL_INVALID_LIMIT = 3
    private const val OPTIONAL_RECHECK_MS = 30_000L
    private const val SECONDARY_PID_PAGE_TIMEOUT_MS = 3_000L
    private const val AUTO_CONNECT_RETRY_MS = 15_000L
    private const val BLUETOOTH_SETTLE_DELAY_MS = 1_000L
    private const val AUTO_CONNECT_QUICK_ATTEMPTS = 12
    private const val AUTO_CONNECT_SLOW_RETRY_MS = 60_000L
    private const val REVERSE_DEBOUNCE_MS = 1_500L
    private const val LOG_INTERVAL_MS = 2_000L
    private val DPF_PID_PAYLOADS = mapOf(0x7A to 7, 0x7C to 9)
}

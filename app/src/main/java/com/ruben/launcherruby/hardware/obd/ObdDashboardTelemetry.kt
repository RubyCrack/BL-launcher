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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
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
    private enum class Pid(val id: Int, val command: String) {
        RPM(0x0C, "010C"), MAP(0x0B, "010B"),
        COOLANT(0x05, "0105"), INTAKE(0x0F, "010F"), OIL(0x5C, "015C"),
        LOAD(0x04, "0104"), THROTTLE(0x11, "0111"),
        BAROMETRIC(0x33, "0133"), VOLTAGE(0x42, "0142")
    }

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
        return ObdDashboardSession(
            scope,
            selectedAdapter(prefs),
            JancarMcuEventMonitor.state
        ) { saved -> readings(app, saved) }.also {
            liveApp = app
            liveScope = scope
            liveSession = it
        }
    }

    fun hasConfiguredAdapter(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(Prefs.Key.OBD_ENABLED, Prefs.Default.OBD_ENABLED) &&
            !prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null).isNullOrBlank()

    internal fun selectedAdapter(prefs: SharedPreferences): Flow<String?> = callbackFlow {
        fun publish() {
            val enabled = prefs.getBoolean(Prefs.Key.OBD_ENABLED, Prefs.Default.OBD_ENABLED)
            trySend(if (enabled) prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null) else null)
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == Prefs.Key.OBD_ENABLED || key == Prefs.Key.OBD_DASHBOARD_ADAPTER) publish()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        publish()
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate()

    fun remember(prefs: SharedPreferences, kind: ObdConnectionKind, address: String) {
        val selected = "$kind|$address"
        if (prefs.getString(Prefs.Key.OBD_DASHBOARD_ADAPTER, null) != selected) C4FapProbe.clearReading()
        prefs.edit().putString(Prefs.Key.OBD_DASHBOARD_ADAPTER, selected).apply()
    }

    fun forget(prefs: SharedPreferences) {
        C4FapProbe.clearReading()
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
    private fun readings(context: Context, saved: String): Flow<ObdLiveState?> {
        var adapterVoltageEnabled = true
        return flow<ObdLiveState?> {
            val kind = ObdConnectionKind.entries.find { it.name == saved.substringBefore('|') }
            val address = saved.substringAfter('|', "")
            if (kind == null || !BluetoothAdapter.checkBluetoothAddress(address)) {
                emit(ObdLiveState.unavailable)
                return@flow
            }

            var backoffMs = RETRY_DELAY_MS
            while (currentCoroutineContext().isActive) {
                val hadAdapterVoltage = adapterVoltageEnabled
                try {
                    emit(ObdLiveState(ObdLiveStage.CONNECTING))
                    val adapter = ObdDiscovery(context).adapter ?: run {
                        emit(ObdLiveState.unavailable)
                        return@flow
                    }
                    if (!adapter.isEnabled) {
                        CanBusDiagnosticLogger.logObd("LIVE_BT_DISABLED")
                    } else {
                        val device = adapter.getRemoteDevice(address)
                        val port = when (kind) {
                            ObdConnectionKind.CLASSIC -> ClassicObdTransport(device)
                            ObdConnectionKind.BLE -> BleObdTransport(context, device)
                        }
                        var loggedAt = SystemClock.elapsedRealtime() - LOG_INTERVAL_MS
                        poll(port, { adapterVoltageEnabled }, { adapterVoltageEnabled = false }, { emit(ObdLiveState(it)) }) { sample ->
                            if (sample != null) backoffMs = RETRY_DELAY_MS
                            emit(if (sample?.hasEcuData == true) ObdLiveState(ObdLiveStage.LIVE, sample) else ObdLiveState.unavailable)
                            val now = SystemClock.elapsedRealtime()
                            if (sample != null && now - loggedAt >= LOG_INTERVAL_MS) {
                                loggedAt = now
                                if (CanBusDiagnosticLogger.isAcceptingEvents) {
                                    CanBusDiagnosticLogger.logObd("LIVE $sample")
                                }
                            }
                        }
                        CanBusDiagnosticLogger.logObd("LIVE_NO_PIDS")
                    }
                } catch (e: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    CanBusDiagnosticLogger.logObd("LIVE_ERROR ${e.javaClass.simpleName}")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: SecurityException) {
                    emit(ObdLiveState.unavailable)
                    return@flow
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    CanBusDiagnosticLogger.logObd("LIVE_ERROR ${e.javaClass.simpleName}")
                }
                emit(ObdLiveState.unavailable)
                if (hadAdapterVoltage && !adapterVoltageEnabled) continue
                delay(backoffMs)
                backoffMs = (backoffMs + RETRY_DELAY_MS).coerceAtMost(MAX_RETRY_DELAY_MS)
            }
        }.flowOn(DispatcherProvider.io).conflate()
    }

    internal suspend fun poll(
        port: ObdTransport,
        adapterVoltageEnabled: () -> Boolean = { true },
        disableAdapterVoltage: () -> Unit = {},
        stage: suspend (ObdLiveStage) -> Unit = {},
        publish: suspend (ObdDashboardReading?) -> Unit
    ) {
        ObdProbe.withSession(port, onLinked = { stage(ObdLiveStage.INITIALIZING) }) {
            stage(ObdLiveStage.CHECKING_ECU)
            try {
                val supported = supportedPids(port)
                if (supported.isEmpty()) return@withSession
                val fast = supported.filter { it == Pid.RPM || it == Pid.MAP }
                val slow = supported.filterNot(fast::contains)
                val needsAdapterVoltage = Pid.VOLTAGE !in supported
                var adapterVoltage: Float? = null
                var lastVoltageRequest = TimeSource.Monotonic.markNow() - 5.seconds
                var next = 0
                val emptySample = ObdDashboardReading()
                var sample = emptySample
                while (true) {
                    for (pid in fast) sample = sample.read(port, pid)
                    if (slow.isNotEmpty()) {
                        sample = sample.read(port, slow[next])
                        next = (next + 1) % slow.size
                    }
                    if (sample == emptySample) {
                        publish(null)
                    } else {
                        publish(if (adapterVoltage == null) sample else sample.copy(adapterVoltage = adapterVoltage))
                        if (needsAdapterVoltage && adapterVoltageEnabled() && lastVoltageRequest.elapsedNow() >= 5.seconds) {
                            lastVoltageRequest = TimeSource.Monotonic.markNow()
                            adapterVoltage = try {
                                ObdHexDecoder.parseVoltage(ObdProbe.exchange(port, null, "ATRV", PID_TIMEOUT_MS))
                            } catch (failure: Exception) {
                                currentCoroutineContext().ensureActive()
                                disableAdapterVoltage()
                                throw failure
                            }
                            if (adapterVoltage == null) disableAdapterVoltage()
                            else publish(sample.copy(adapterVoltage = adapterVoltage))
                        }
                    }
                    delay(POLL_DELAY_MS)
                }
            } finally {
                // The UI can drop stale data while Bluetooth still owns the old session.
                if (currentCoroutineContext().isActive) publish(null)
            }
        }
    }

    private suspend fun supportedPids(port: ObdTransport): List<Pid> {
        val masks = mutableListOf<Int>()
        for ((page, command) in listOf("0100", "0120", "0140").withIndex()) {
            // An exchange without the ELM prompt leaves the stream unsafe for the next command.
            val raw = ObdProbe.exchange(port, null, command, if (page == 0) 8_000L else SECONDARY_PID_PAGE_TIMEOUT_MS)
            val mask = ObdHexDecoder.supportedPidMask(raw, page * 32) ?: break
            masks += mask
            if (!ObdHexDecoder.isPidSupported(mask, 32)) break
        }
        return Pid.entries.filter { pid ->
            val offset = pid.id - 1
            ObdHexDecoder.isPidSupported(masks.getOrNull(offset / 32), offset % 32 + 1)
        }
    }

    private suspend fun ObdDashboardReading.read(port: ObdTransport, pid: Pid): ObdDashboardReading {
        val raw = ObdProbe.exchange(port, null, pid.command, PID_TIMEOUT_MS)
        fun byte(): Int? = ObdHexDecoder.extractHexBytes(raw, pid.id, 1)?.first()
        return when (pid) {
            Pid.RPM -> copy(rpm = ObdHexDecoder.decodeRpm(raw))
            Pid.COOLANT -> copy(coolantC = ObdHexDecoder.decodeCoolant(raw))
            Pid.LOAD -> copy(loadPercent = ObdHexDecoder.decodeEngineLoad(raw))
            Pid.INTAKE -> copy(intakeC = byte()?.minus(40))
            Pid.OIL -> copy(oilC = byte()?.takeIf { it > 0 }?.minus(40))
            Pid.THROTTLE -> copy(throttlePercent = byte()?.let { it * 100f / 255f })
            Pid.MAP -> copy(mapKpa = byte())
            Pid.BAROMETRIC -> copy(barometricKpa = byte())
            Pid.VOLTAGE -> {
                val bytes = ObdHexDecoder.extractHexBytes(raw, pid.id, 2)
                copy(moduleVoltage = bytes?.let { ((it[0] shl 8) or it[1]) / 1_000f }?.takeIf { it in 0f..30f })
            }
        }
    }

    private const val POLL_DELAY_MS = 250L
    private const val PID_TIMEOUT_MS = 1_250L
    private const val SECONDARY_PID_PAGE_TIMEOUT_MS = 3_000L
    private const val RETRY_DELAY_MS = 10_000L
    private const val MAX_RETRY_DELAY_MS = 30_000L
    private const val REVERSE_DEBOUNCE_MS = 1_500L
    private const val LOG_INTERVAL_MS = 2_000L
}

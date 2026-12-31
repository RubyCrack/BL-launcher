package com.ruben.launcherruby.hardware.obd

import android.os.SystemClock
import com.ruben.launcherruby.utils.McuState
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class ObdLiveStage { UNAVAILABLE, CONNECTING, INITIALIZING, CHECKING_ECU, READING_FAP, LIVE }
internal data class ObdPidReading(
    val value: Number?,
    val unit: String,
    val receivedAtMs: Long,
    val latencyMs: Long,
    val intervalMs: Long?,
    val status: ObdPidStatus,
    val milOn: Boolean? = null
)

internal enum class ObdPidStatus { OK, NO_DATA, INVALID_RESPONSE }

internal enum class ObdLiveFailure {
    BLUETOOTH_UNAVAILABLE, BLUETOOTH_DISABLED, PERMISSION, ADAPTER_TIMEOUT,
    UNRECOGNIZED_ADAPTER, ECU_UNAVAILABLE, TRANSPORT
}

internal data class ObdLiveState(
    val stage: ObdLiveStage,
    val reading: ObdDashboardReading? = null,
    val pids: Map<String, ObdPidReading?> = emptyMap(),
    val awaitingPids: Set<String> = emptySet(),
    val failure: ObdLiveFailure? = null
) {
    companion object { val unavailable = ObdLiveState(ObdLiveStage.UNAVAILABLE) }
}

internal data class C4FapSnapshot(
    val result: C4FapResult,
    val atMillis: Long,
    val lastReading: C4FapReading?,
    val diagnostics: ObdManualDiagnostics? = null
)

internal class C4FapState(
    selection: StateFlow<String?>,
    private val power: StateFlow<McuState>,
    private val elapsedMs: () -> Long = SystemClock::elapsedRealtime,
    private val selectedAdapter: () -> String?
) {
    private data class Entry(
        val adapter: String,
        val powerRevision: Long,
        val snapshot: C4FapSnapshot,
        val automaticAttempts: Int,
        val retryAtMs: Long?
    )

    private val entry = MutableStateFlow<Entry?>(null)
    val snapshots = combine(entry, selection, power) { recorded, selected, current ->
        recorded.snapshotFor(selected, current)
    }.distinctUntilChanged()
    val readings = snapshots.map { it?.lastReading }.distinctUntilChanged()

    fun current(): C4FapSnapshot? = entry.value.snapshotFor(selectedAdapter(), power.value)

    class ManualRead(val adapter: String, val revision: Long, val trace: ObdTrace) {
        val done = CompletableDeferred<Result<Unit>>()
    }

    // Only the polling coroutine owns the ELM stream. Hand off between complete PID exchanges.
    private val manualReads = Channel<ManualRead>(Channel.RENDEZVOUS)

    suspend fun requestRead(adapter: String, revision: Long, trace: ObdTrace) {
        if (!admits(adapter, revision)) throw IOException("FAP session is no longer available")
        val request = ManualRead(adapter, revision, trace)
        try {
            withTimeout(15_000L) { manualReads.send(request) }
            request.done.await().getOrThrow()
        } finally {
            request.done.cancel()
        }
    }

    fun takeRequest(adapter: String, revision: Long): ManualRead? {
        val request = manualReads.tryReceive().getOrNull() ?: return null
        if (request.adapter == adapter && request.revision == revision &&
            request.done.isActive && admits(adapter, revision)) return request
        request.done.complete(Result.failure(IOException("FAP session changed before reading")))
        return null
    }

    fun canReadAutomatically(adapter: String, revision: Long): Boolean {
        if (!admits(adapter, revision)) return false
        val attempt = entry.value?.takeIf { it.adapter == adapter && it.powerRevision == revision }
            ?: return true
        if (attempt.snapshot.lastReading != null || attempt.snapshot.result == C4FapResult.Unvalidated) return false
        if (attempt.automaticAttempts == 0) return true
        return attempt.retryAtMs?.let { elapsedMs() >= it } == true
    }

    fun publish(
        adapter: String,
        powerRevision: Long,
        result: C4FapResult,
        automatic: Boolean = false,
        trace: ObdTrace? = null
    ): Boolean {
        val now = System.currentTimeMillis()
        val reading = (result as? C4FapResult.Success)?.reading
        val diagnostics = if (automatic) null else trace?.diagnosticsSnapshot()
            ?.takeIf { it.diagnosticValues.isNotEmpty() || it.dtcs.isNotEmpty() || it.eolys != null }
            ?.copy(atMillis = now)
        return ObdDiagnosticRecording.recordFapAttempt(automatic) {
            var accepted: C4FapSnapshot? = null
            entry.update { previous ->
                accepted = null
                if (!admits(adapter, powerRevision)) return@update previous
                val sameCycle = previous?.takeIf { it.adapter == adapter && it.powerRevision == powerRevision }
                val attempts = (sameCycle?.automaticAttempts ?: 0) + if (automatic) 1 else 0
                val retryAtMs = when {
                    result is C4FapResult.Success || result == C4FapResult.Unvalidated -> null
                    automatic -> if (attempts == 1 && (result == C4FapResult.TimedOut || result == C4FapResult.Transient)) {
                        elapsedMs() + FAP_RETRY_DELAY_MS
                    } else null
                    else -> sameCycle?.retryAtMs
                }
                val retained = sameCycle?.snapshot?.lastReading?.takeUnless {
                    result == C4FapResult.Unvalidated && it.format.provisional
                }
                val extras = if (automatic) sameCycle?.snapshot?.diagnostics else diagnostics
                val snapshot = C4FapSnapshot(result, now, reading ?: retained, extras)
                accepted = snapshot
                Entry(adapter, powerRevision, snapshot, attempts, retryAtMs)
            }
            accepted
        }
    }

    fun clear() { entry.value = null }

    private companion object { const val FAP_RETRY_DELAY_MS = 30_000L }

    private fun admits(adapter: String, revision: Long): Boolean {
        val current = power.value
        return current.powerAwake && !current.reverseActive && current.powerRevision == revision &&
            selectedAdapter() == adapter
    }

    private fun Entry?.snapshotFor(adapter: String?, current: McuState): C4FapSnapshot? =
        this?.takeIf { current.powerAwake && it.powerRevision == current.powerRevision && it.adapter == adapter }?.snapshot
}

internal class ObdDashboardSession(
    scope: CoroutineScope,
    adapter: Flow<String?>,
    power: StateFlow<McuState>,
    currentSelection: (() -> String?)? = null,
    read: (String, C4FapState) -> Flow<ObdLiveState?>
) {
    private val selection = adapter.stateIn(scope, SharingStarted.Eagerly, null)
    val fap = C4FapState(selection, power, selectedAdapter = currentSelection ?: { selection.value })
    private val state = MutableStateFlow(ObdLiveState.unavailable)
    val states = state.asStateFlow()
    private val pauseCount = MutableStateFlow(0)
    private val useLock = Mutex()

    init {
        scope.launch {
            combine(selection, pauseCount) { selected, pauses ->
                selected.takeIf { pauses == 0 }
            }.distinctUntilChanged()
                .onEach { state.value = ObdLiveState.unavailable }
                .collectLatest { selected ->
                    if (selected == null) return@collectLatest
                    useLock.withLock {
                        if (pauseCount.value > 0) return@withLock
                        val source = read(selected, fap)
                        ObdDashboardTelemetry.observe(source, {
                            if (pauseCount.value == 0) state.value = it ?: ObdLiveState.unavailable
                        }, power)
                    }
                }
        }
    }

    suspend fun <T> pausePolling(block: suspend () -> T): T {
        pauseCount.update { it + 1 }
        state.value = ObdLiveState.unavailable
        try {
            return useLock.withLock { block() }
        } finally {
            pauseCount.update { it - 1 }
        }
    }
}

package com.ruben.launcherruby.hardware.obd

import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class ObdLiveStage { UNAVAILABLE, CONNECTING, INITIALIZING, CHECKING_ECU, LIVE }
internal data class ObdPidReading(
    val value: Number?,
    val unit: String,
    val receivedAtMs: Long,
    val latencyMs: Long,
    val intervalMs: Long?,
    val status: ObdPidStatus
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

@OptIn(ExperimentalCoroutinesApi::class)
internal class ObdDashboardSession(
    scope: CoroutineScope,
    adapter: Flow<String?>,
    power: StateFlow<McuState>,
    read: (String) -> Flow<ObdLiveState?>
) {
    private val state = MutableStateFlow(ObdLiveState.unavailable)
    val states = state.asStateFlow()
    private val pauseCount = MutableStateFlow(0)
    private val useLock = Mutex()

    init {
        scope.launch {
            val demand = state.subscriptionCount
                .map { it > 0 }
                .distinctUntilChanged()
                .transformLatest { requested ->
                    // Android pauses one activity before resuming the next.
                    if (!requested) delay(HANDOFF_MS)
                    emit(requested)
                }
            combine(demand, adapter, pauseCount) { requested, selected, pauses ->
                selected.takeIf { requested && pauses == 0 }
            }.distinctUntilChanged()
                .onEach { state.value = ObdLiveState.unavailable }
                .collectLatest { selected ->
                    if (selected == null) return@collectLatest
                    useLock.withLock {
                        if (pauseCount.value > 0) return@withLock
                        val source = read(selected).onStart { state.subscriptionCount.first { it > 0 } }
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

    private companion object {
        const val HANDOFF_MS = 1_000L
    }
}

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

@OptIn(ExperimentalCoroutinesApi::class)
internal class ObdDashboardSession(
    scope: CoroutineScope,
    adapter: Flow<String?>,
    power: StateFlow<McuState>,
    read: (String) -> Flow<ObdDashboardReading?>
) {
    private val reading = MutableStateFlow<ObdDashboardReading?>(null)
    val readings = reading.asStateFlow()
    private val pauseCount = MutableStateFlow(0)
    private val useLock = Mutex()

    init {
        scope.launch {
            val demand = reading.subscriptionCount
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
                .onEach { reading.value = null }
                .collectLatest { selected ->
                    if (selected == null) return@collectLatest
                    useLock.withLock {
                        if (pauseCount.value > 0) return@withLock
                        val source = read(selected).onStart { reading.subscriptionCount.first { it > 0 } }
                        ObdDashboardTelemetry.observe(source, { if (pauseCount.value == 0) reading.value = it }, power)
                    }
                }
        }
    }

    suspend fun <T> pausePolling(block: suspend () -> T): T {
        pauseCount.update { it + 1 }
        reading.value = null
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

package com.ruben.launcherruby.core.diagnostics.recording

/** Explicit ownership of the two independent capture/export operations. */
internal class CombinedRecordingCoordinator(
    private val newSession: () -> DiagnosticSessionContext,
    private val startPerformance: (DiagnosticSessionContext) -> Boolean,
    private val startCan: (DiagnosticSessionContext, (Boolean) -> Unit) -> Boolean,
    private val stopPerformance: (DiagnosticSessionContext, (Boolean) -> Unit) -> Unit,
    private val stopCan: (DiagnosticSessionContext, (Boolean) -> Unit) -> Unit,
    private val onState: (State) -> Unit = {}
) {
    enum class Phase { IDLE, STARTING, RECORDING, STOPPING }
    data class State(
        val phase: Phase = Phase.IDLE,
        val session: DiagnosticSessionContext? = null,
        val canSaved: Boolean? = null,
        val performanceSaved: Boolean? = null,
        val error: String? = null
    ) {
        val owned: Boolean get() = phase != Phase.IDLE
        val busy: Boolean get() = phase == Phase.STARTING || phase == Phase.STOPPING
        val active: Boolean get() = phase == Phase.STARTING || phase == Phase.RECORDING
    }
    private val lock = Any()
    @Volatile var state = State()
        private set

    fun start(): Boolean = synchronized(lock) {
        if (state.owned) return@synchronized false
        val session = newSession()
        update(State(phase = Phase.STARTING, session = session))
        val performanceStarted = runCatching { startPerformance(session) }.getOrDefault(false)
        if (!performanceStarted) {
            stopLocked("No se pudo iniciar rendimiento")
            return@synchronized false
        }
        val canStarted = runCatching {
            startCan(session) { ready -> onCanReady(session.id, ready) }
        }.getOrDefault(false)
        if (!canStarted) stopLocked("No se pudo iniciar CAN")
        canStarted && state.active
    }

    fun clearCompletedResult(): Boolean = synchronized(lock) {
        if (state.owned) return@synchronized false
        update(State())
        true
    }

    fun stop(): Boolean = synchronized(lock) { stopLocked() }

    fun fail(sessionId: String) = synchronized(lock) {
        if (state.session?.id == sessionId && state.active) {
            stopLocked("Registro CAN interrumpido")
        }
    }

    private fun onCanReady(sessionId: String, ready: Boolean) = synchronized(lock) {
        if (state.session?.id != sessionId || state.phase != Phase.STARTING) return@synchronized
        if (ready) update(state.copy(phase = Phase.RECORDING))
        else stopLocked("No se pudo abrir el registro CAN")
    }

    private fun stopLocked(error: String? = null): Boolean {
        val session = state.session ?: return false
        if (!state.active) return false
        update(state.copy(phase = Phase.STOPPING, error = error ?: state.error))
        // Freeze frames before CAN closes; failure of either operation cannot skip the other.
        runCatching { stopPerformance(session) { finish(session.id, false, it) } }
            .onFailure { finish(session.id, false, false) }
        runCatching { stopCan(session) { finish(session.id, true, it) } }
            .onFailure { finish(session.id, true, false) }
        return true
    }

    private fun finish(sessionId: String, can: Boolean, saved: Boolean) = synchronized(lock) {
        if (state.session?.id != sessionId || state.phase != Phase.STOPPING) return@synchronized
        if ((can && state.canSaved != null) || (!can && state.performanceSaved != null)) return@synchronized
        val next = if (can) state.copy(canSaved = saved) else state.copy(performanceSaved = saved)
        update(if (next.canSaved != null && next.performanceSaved != null) next.copy(phase = Phase.IDLE) else next)
    }

    private fun update(next: State) {
        state = next
        onState(next)
    }
}

package com.ruben.launcherruby.core.diagnostics.recording

class CombinedRecordingCoordinator(
    private val newSession: (Set<DiagnosticSource>) -> DiagnosticSessionContext,
    private val startSource: (DiagnosticSource, DiagnosticSessionContext, (Boolean) -> Unit) -> Boolean,
    private val stopSource: (DiagnosticSource, DiagnosticSessionContext, (Boolean) -> Unit) -> Unit,
    private val onState: (State) -> Unit = {}
) {
    enum class Phase { IDLE, STARTING, RECORDING, STOPPING }

    data class State(
        val phase: Phase = Phase.IDLE,
        val session: DiagnosticSessionContext? = null,
        val saved: Map<DiagnosticSource, Boolean> = emptyMap(),
        val error: String? = null
    ) {
        val owned: Boolean get() = phase != Phase.IDLE
        val busy: Boolean get() = phase == Phase.STARTING || phase == Phase.STOPPING
        val active: Boolean get() = phase == Phase.STARTING || phase == Phase.RECORDING
        val canSaved: Boolean? get() = saved[DiagnosticSource.CAN]
        val performanceSaved: Boolean? get() = saved[DiagnosticSource.PERFORMANCE]
    }

    private data class StopPlan(
        val session: DiagnosticSessionContext,
        val sources: List<DiagnosticSource>
    )

    private val lock = Any()
    private val notifyLock = Any()
    private val awaitingReady = mutableSetOf<DiagnosticSource>()
    private val pendingNotifications = ArrayDeque<State>()
    @Volatile var state = State()
        private set

    fun start(sources: Set<DiagnosticSource> = DiagnosticSessionContext.Mode.COMBINED.defaultSources): Boolean {
        val (session, ordered) = synchronized(lock) {
            if (state.owned || sources.isEmpty()) return false
            val created = newSession(sources.toSet())
            awaitingReady.clear()
            awaitingReady.addAll(created.sources)
            commitStateLocked(State(Phase.STARTING, created))
            created to orderedSources(created)
        }
        drainNotifications()
        for (source in ordered) {
            val stillStarting = synchronized(lock) { state.session?.id == session.id && state.active }
            if (!stillStarting) return false
            val accepted = runCatching {
                startSource(source, session) { ready -> onReady(session.id, source, ready) }
            }.getOrDefault(false)
            if (!accepted) {
                val plan = synchronized(lock) {
                    if (state.session?.id == session.id) prepareStopLocked("No se pudo iniciar ${source.label}") else null
                }
                drainNotifications()
                plan?.let(::executeStopPlan)
                return false
            }
            val stillOwnedActive = synchronized(lock) { state.session?.id == session.id && state.active }
            if (!stillOwnedActive) {
                runCatching { stopSource(source, session) {} }
                return false
            }
        }
        return synchronized(lock) { state.session?.id == session.id && state.active }
    }

    fun clearCompletedResult(): Boolean {
        val cleared = synchronized(lock) {
            if (state.owned) return false
            commitStateLocked(State())
            true
        }
        if (cleared) drainNotifications()
        return cleared
    }

    fun stop(): Boolean {
        val plan = synchronized(lock) { prepareStopLocked() } ?: return false
        drainNotifications()
        executeStopPlan(plan)
        return true
    }

    fun fail(sessionId: String, source: DiagnosticSource = DiagnosticSource.CAN) {
        val plan = synchronized(lock) {
            if (state.session?.id == sessionId && state.active) {
                prepareStopLocked("Registro ${source.label} interrumpido")
            } else null
        }
        drainNotifications()
        plan?.let(::executeStopPlan)
    }

    private fun onReady(id: String, source: DiagnosticSource, ready: Boolean) {
        val stopPlan = synchronized(lock) {
            if (state.session?.id != id || state.phase != Phase.STARTING || !awaitingReady.remove(source)) return
            if (!ready) {
                prepareStopLocked("No se pudo abrir el registro ${source.label}")
            } else {
                if (awaitingReady.isEmpty()) commitStateLocked(state.copy(phase = Phase.RECORDING))
                null
            }
        }
        drainNotifications()
        stopPlan?.let(::executeStopPlan)
    }

    private fun prepareStopLocked(error: String? = null): StopPlan? {
        val session = state.session ?: return null
        if (!state.active) return null
        commitStateLocked(state.copy(phase = Phase.STOPPING, error = error ?: state.error))
        return StopPlan(session, orderedSources(session))
    }

    private fun executeStopPlan(plan: StopPlan) {
        for (source in plan.sources) {
            runCatching { stopSource(source, plan.session) { finish(plan.session.id, source, it) } }
                .onFailure { finish(plan.session.id, source, false) }
        }
    }

    private fun finish(id: String, source: DiagnosticSource, saved: Boolean) {
        val changed = synchronized(lock) {
            val session = state.session ?: return
            if (session.id != id || state.phase != Phase.STOPPING || source in state.saved) return
            val results = state.saved + (source to saved)
            val phase = if (results.keys == session.sources) Phase.IDLE else Phase.STOPPING
            commitStateLocked(state.copy(phase = phase, saved = results))
            true
        }
        if (changed) drainNotifications()
    }

    // Freeze the performance capture before submitting the other file exports.
    private fun orderedSources(session: DiagnosticSessionContext) =
        listOf(DiagnosticSource.PERFORMANCE, DiagnosticSource.CAN, DiagnosticSource.OBD).filter(session.sources::contains)

    private fun commitStateLocked(next: State) {
        state = next
        pendingNotifications.addLast(next)
    }

    private fun drainNotifications() = synchronized(notifyLock) {
        while (true) {
            val next = synchronized(lock) { pendingNotifications.removeFirstOrNull() } ?: break
            onState(next)
        }
    }
}

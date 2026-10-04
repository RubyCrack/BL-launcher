package com.ruben.launcherruby.core.diagnostics.recording

/** Main-thread coordinator. Owns operations, never a screen or permission launcher. */
internal class RecordingTransitionCoordinator(private val port: Port, private val onState: (State) -> Unit = {}) {
    enum class Target { PERFORMANCE, FPS, STOP_COMBINED }
    enum class Phase { IDLE, AWAITING_PERMISSION, EXPORTING }
    enum class Result { IGNORED, REQUEST_PERMISSION, STARTED }
    data class State(val phase: Phase = Phase.IDLE, val target: Target? = null) {
        val busy: Boolean get() = phase != Phase.IDLE
    }
    data class Snapshot(
        val canAccepting: Boolean = false,
        val canClosing: Boolean = false,
        val canToken: Long = 0,
        val performanceActive: Boolean = false,
        val fpsActive: Boolean = false,
        val exporting: Boolean = false,
        val combinedId: String? = null,
        val combinedStopping: Boolean = false
    )
    interface Port {
        fun snapshot(): Snapshot
        fun stopCan(target: Target, complete: (Boolean) -> Unit)
        fun start(target: Target): Boolean
        fun stopCombined()
        fun permissionDenied(target: Target)
        fun completed(target: Target, saved: Boolean, started: Boolean)
    }
    var state = State()
        private set
    private var generation = 0L
    private var expectedCanToken = 0L
    private var expectedCombinedId: String? = null

    fun request(target: Target, needsPermission: Boolean): Result {
        if (state.busy) return Result.IGNORED
        val snapshot = port.snapshot()
        if (!eligible(target, snapshot)) return Result.IGNORED
        generation++
        expectedCanToken = snapshot.canToken
        expectedCombinedId = snapshot.combinedId
        update(State(if (needsPermission) Phase.AWAITING_PERMISSION else Phase.EXPORTING, target))
        if (needsPermission) return Result.REQUEST_PERMISSION
        execute(target)
        return Result.STARTED
    }

    fun permissionResult(granted: Boolean) {
        if (state.phase != Phase.AWAITING_PERMISSION) return
        val target = requireNotNull(state.target)
        if (!granted) {
            cancel()
            port.permissionDenied(target)
            return
        }
        execute(target)
    }

    /** Explicit stop elsewhere cancels the handoff, including any late export callback. */
    fun cancel() {
        generation++
        update(State())
    }

    private fun execute(target: Target) {
        val current = port.snapshot()
        val sameSession = if (target == Target.STOP_COMBINED) current.combinedId == expectedCombinedId
            else current.canToken == expectedCanToken
        if (!sameSession || !eligible(target, current)) {
            cancel()
            return
        }
        update(State(Phase.EXPORTING, target))
        if (target == Target.STOP_COMBINED) {
            port.stopCombined()
            update(State()) // CombinedRecordingCoordinator owns the asynchronous stop.
            return
        }
        val operation = generation
        port.stopCan(target) { saved ->
            if (generation != operation || state.phase != Phase.EXPORTING) return@stopCan
            val next = port.snapshot()
            val vacant = next.canToken == expectedCanToken && !next.canAccepting && !next.canClosing && !next.performanceActive &&
                !next.fpsActive && !next.exporting && next.combinedId == null
            val started = vacant && port.start(target)
            update(State())
            port.completed(target, saved, started)
        }
    }

    private fun eligible(target: Target, snapshot: Snapshot): Boolean =
        if (target == Target.STOP_COMBINED) snapshot.combinedId != null && !snapshot.combinedStopping
        else snapshot.canAccepting && !snapshot.canClosing && !snapshot.performanceActive &&
            !snapshot.fpsActive && !snapshot.exporting && snapshot.combinedId == null

    private fun update(next: State) {
        state = next
        onState(next)
    }
}

package com.ruben.launcherruby.ui.home.startup.overlay

import com.ruben.launcherruby.ui.home.startup.AutoResumeOverlayReturnController.Event

/** Main-thread state of the five-second return; independent of windows and Android timers. */
internal class AutoResumeCountdownController(
    private val render: (State) -> Unit,
    private val send: (Event) -> Unit
) {
    enum class Phase { IDLE, COUNTING, MANUAL, FINISHED }
    data class State(val phase: Phase = Phase.IDLE, val seconds: Long = 5L, val progress: Int = 100)
    var state = State()
        private set
    private var generation = 0L

    fun start(): Long {
        generation++
        update(State(Phase.COUNTING))
        return generation
    }

    fun tick(session: Long, remainingMs: Long) {
        if (session != generation || state.phase != Phase.COUNTING) return
        val remaining = remainingMs.coerceIn(0L, DURATION_MS)
        val seconds = (remaining + 999L) / 1000L
        update(State(Phase.COUNTING, seconds, (seconds * 100L / (DURATION_MS / 1000L)).toInt()))
    }

    fun finish(session: Long) {
        if (session == generation && state.phase == Phase.COUNTING) terminate(Event.RETURN)
    }

    fun click() {
        when (state.phase) {
            Phase.COUNTING -> { update(state.copy(phase = Phase.MANUAL)); send(Event.MANUAL) }
            Phase.MANUAL -> terminate(Event.RETURN)
            else -> Unit
        }
    }

    fun cancel() = terminate(Event.CANCELLED)
    fun unavailable() = terminate(Event.UNAVAILABLE)
    fun destroy() {
        if (state.phase == Phase.COUNTING || state.phase == Phase.MANUAL) terminate(Event.UNAVAILABLE)
    }

    private fun terminate(event: Event) {
        if (state.phase == Phase.FINISHED) return
        update(state.copy(phase = Phase.FINISHED))
        send(event)
    }

    private fun update(next: State) {
        if (next == state) return
        state = next
        render(next)
    }

    companion object {
        const val DURATION_MS = 5_000L
        const val TICK_INTERVAL_MS = 1_000L
    }
}

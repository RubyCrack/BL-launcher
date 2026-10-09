package com.ruben.launcherruby.ui.home.startup

/** Main-thread owner of one overlay return. Android window/timer details stay in the service. */
internal class AutoResumeOverlayReturnController(
    private val showOverlay: ((Event) -> Unit) -> Boolean,
    private val stopOverlay: () -> Unit,
    private val canReturnHome: () -> Boolean,
    private val returnHome: () -> Unit,
    private val fallback: () -> Unit,
    private val onFinished: () -> Unit
) {
    enum class Event(val code: Int) { RETURN(1), MANUAL(2), UNAVAILABLE(3), CANCELLED(4) }
    var isActive = false
        private set
    private var generation = 0L
    var isManual = false
        private set

    fun start() {
        if (isManual) return
        cancel()
        val session = ++generation
        isActive = true
        val started = runCatching {
            showOverlay { event ->
                if (session == generation && isActive) handle(event)
            }
        }.getOrDefault(false)
        if (!started && session == generation && isActive) handle(Event.UNAVAILABLE)
    }

    fun cancel() {
        generation++
        isManual = false
        if (!isActive) return
        isActive = false
        stopOverlay()
        onFinished()
    }

    private fun handle(event: Event) {
        when (event) {
            Event.MANUAL -> isManual = true
            Event.CANCELLED -> cancel()
            Event.RETURN -> {
                cancel()
                if (canReturnHome()) returnHome()
            }
            Event.UNAVAILABLE -> {
                val wasManual = isManual
                cancel()
                // Losing the window must not undo the user's choice to stay.
                isManual = wasManual
                if (!wasManual && canReturnHome()) fallback()
            }
        }
    }
}

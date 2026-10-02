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
    private var manual = false

    fun start() {
        cancel()
        val session = ++generation
        isActive = true
        manual = false
        val started = runCatching {
            showOverlay { event ->
                if (session == generation && isActive) handle(event)
            }
        }.getOrDefault(false)
        if (!started && session == generation && isActive) handle(Event.UNAVAILABLE)
    }

    fun cancel() {
        generation++
        if (!isActive) return
        isActive = false
        manual = false
        stopOverlay()
        onFinished()
    }

    private fun handle(event: Event) {
        when (event) {
            Event.MANUAL -> manual = true // Keep ownership so a GENERAL timer cannot replace it.
            Event.CANCELLED -> cancel()
            Event.RETURN -> {
                cancel()
                if (canReturnHome()) returnHome()
            }
            Event.UNAVAILABLE -> {
                val useFallback = !manual
                cancel()
                if (useFallback && canReturnHome()) fallback()
            }
        }
    }
}

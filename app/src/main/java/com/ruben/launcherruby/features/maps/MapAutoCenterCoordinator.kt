package com.ruben.launcherruby.features.maps

internal enum class MapAutoCenterTransition(val diagnosticAction: String) {
    PAUSE("pause"),
    EXPIRY("expiry"),
    MANUAL_RESUME("manual_resume")
}

internal class MapAutoCenterCoordinator(
    private val pauseDurationMs: Long = DEFAULT_PAUSE_DURATION_MS,
    private val onPausedChanged: (Boolean) -> Unit = {},
    private val onTransition: (MapAutoCenterTransition) -> Unit = {}
) {
    private var pausedUntilMs: Long? = null
    private var released = false

    fun pause(nowMs: Long): Long? {
        if (released) return null

        val deadlineMs = nowMs + pauseDurationMs
        val wasPaused = pausedUntilMs != null
        pausedUntilMs = deadlineMs
        if (!wasPaused) {
            onPausedChanged(true)
            onTransition(MapAutoCenterTransition.PAUSE)
        }
        return deadlineMs
    }

    fun resume() {
        if (!released) clearPause(MapAutoCenterTransition.MANUAL_RESUME)
    }

    fun release() {
        if (released) return
        clearPause(transition = null)
        released = true
    }

    fun isPaused(nowMs: Long): Boolean {
        if (released) return false
        val deadlineMs = pausedUntilMs ?: return false
        if (nowMs < deadlineMs) return true

        clearPause(MapAutoCenterTransition.EXPIRY)
        return false
    }

    private fun clearPause(transition: MapAutoCenterTransition?) {
        if (pausedUntilMs == null) return
        pausedUntilMs = null
        onPausedChanged(false)
        transition?.let(onTransition)
    }

    private companion object {
        private const val DEFAULT_PAUSE_DURATION_MS = 15_000L
    }
}

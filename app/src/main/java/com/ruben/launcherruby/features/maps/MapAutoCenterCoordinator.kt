package com.ruben.launcherruby.features.maps

class MapAutoCenterCoordinator(
    private val pauseDurationMs: Long = DEFAULT_PAUSE_DURATION_MS,
    private val onPausedChanged: (Boolean) -> Unit = {}
) {
    private var pausedUntilMs: Long? = null
    private var released = false

    fun pause(nowMs: Long): Long? {
        if (released) return null

        val deadlineMs = nowMs + pauseDurationMs
        val wasPaused = pausedUntilMs != null
        pausedUntilMs = deadlineMs
        if (!wasPaused) onPausedChanged(true)
        return deadlineMs
    }

    fun resume() {
        if (!released) clearPause()
    }

    fun release() {
        if (released) return
        clearPause()
        released = true
    }

    fun isPaused(nowMs: Long): Boolean {
        if (released) return false
        val deadlineMs = pausedUntilMs ?: return false
        if (nowMs < deadlineMs) return true

        clearPause()
        return false
    }

    private fun clearPause() {
        if (pausedUntilMs == null) return
        pausedUntilMs = null
        onPausedChanged(false)
    }

    private companion object {
        private const val DEFAULT_PAUSE_DURATION_MS = 15_000L
    }
}

package com.ruben.launcherruby.hardware.canbus.diagnostics

/** Tracks sparse gaps between parsed Jancar Dashboard callbacks for one diagnostic session. */
internal class DashboardSignalGapTracker(
    private val gapThresholdMs: Long = DEFAULT_GAP_THRESHOLD_MS
) {
    private data class GapOrigin(val elapsedMs: Long, val label: String)

    private var sessionToken: Long? = null
    private var sessionStartElapsedMs: Long? = null
    private var lastCallbackElapsedMs = NO_CALLBACK
    private var activeGapOrigin: GapOrigin? = null

    init {
        require(gapThresholdMs > 0L)
    }

    @Synchronized
    fun startSession(token: Long, sessionStartElapsedMs: Long) {
        this.sessionToken = token
        this.sessionStartElapsedMs = sessionStartElapsedMs
        lastCallbackElapsedMs = NO_CALLBACK
        activeGapOrigin = null
    }

    @Synchronized
    fun check(token: Long, nowElapsedMs: Long): List<String> {
        if (!isCurrent(token)) return emptyList()
        val origin = currentOrigin() ?: return emptyList()
        if (activeGapOrigin != null || elapsedSince(nowElapsedMs, origin.elapsedMs) < gapThresholdMs) {
            return emptyList()
        }
        activeGapOrigin = origin
        return listOf(gapStartEvent(origin, nowElapsedMs))
    }

    @Synchronized
    fun onDashboardCallback(token: Long, callbackElapsedMs: Long): List<String> {
        if (!isCurrent(token)) return emptyList()
        val sessionStart = sessionStartElapsedMs ?: return emptyList()
        val previousCallback = lastCallbackElapsedMs
        val firstCallback = previousCallback == NO_CALLBACK
        if (!firstCallback && activeGapOrigin == null &&
            elapsedSince(callbackElapsedMs, previousCallback) < gapThresholdMs
        ) {
            lastCallbackElapsedMs = maxOf(lastCallbackElapsedMs, callbackElapsedMs)
            return emptyList()
        }

        val origin = currentOrigin() ?: return emptyList()
        val events = mutableListOf<String>()

        if (activeGapOrigin == null &&
            elapsedSince(callbackElapsedMs, origin.elapsedMs) >= gapThresholdMs
        ) {
            activeGapOrigin = origin
            events += gapStartEvent(origin, callbackElapsedMs)
        }

        activeGapOrigin?.let { gap ->
            events += "DASHBOARD_SIGNAL_GAP_END origin=${gap.label} " +
                "durationMs=${elapsedSince(callbackElapsedMs, gap.elapsedMs)} " +
                "sinceSessionStartMs=${elapsedSince(callbackElapsedMs, sessionStart)}"
            activeGapOrigin = null
        }

        if (firstCallback) {
            events += "DASHBOARD_SIGNAL_FIRST_CALLBACK " +
                "timeToFirstCallbackMs=${elapsedSince(callbackElapsedMs, sessionStart)} " +
                "deviceUptimeMs=$callbackElapsedMs"
        }
        lastCallbackElapsedMs = maxOf(lastCallbackElapsedMs, callbackElapsedMs)
        return events
    }

    @Synchronized
    fun stopSession(token: Long): List<String> {
        if (!isCurrent(token)) return emptyList()
        sessionToken = null
        sessionStartElapsedMs = null
        lastCallbackElapsedMs = NO_CALLBACK
        activeGapOrigin = null
        return emptyList()
    }

    private fun isCurrent(token: Long): Boolean = sessionToken == token

    private fun currentOrigin(): GapOrigin? = when (val lastCallback = lastCallbackElapsedMs) {
        NO_CALLBACK -> sessionStartElapsedMs?.let { GapOrigin(it, "session_start") }
        else -> GapOrigin(lastCallback, "last_callback")
    }

    private fun gapStartEvent(origin: GapOrigin, nowElapsedMs: Long): String {
        val sessionStart = requireNotNull(sessionStartElapsedMs)
        return "DASHBOARD_SIGNAL_GAP_START origin=${origin.label} " +
            "sinceSessionStartMs=${elapsedSince(nowElapsedMs, sessionStart)} " +
            "gapAgeMs=${elapsedSince(nowElapsedMs, origin.elapsedMs)} " +
            "thresholdMs=$gapThresholdMs"
    }

    private fun elapsedSince(nowElapsedMs: Long, startElapsedMs: Long): Long =
        (nowElapsedMs - startElapsedMs).coerceAtLeast(0L)

    private companion object {
        const val DEFAULT_GAP_THRESHOLD_MS = 5_000L
        const val NO_CALLBACK = Long.MIN_VALUE
    }
}

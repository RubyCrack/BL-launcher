package com.ruben.launcherruby.features.music.session

import com.ruben.launcherruby.core.diagnostics.recording.ChangedOrHeartbeatGate

internal data class MusicAutoResumeSession(
    val packageName: String,
    val playingOrBuffering: Boolean,
    val playAllowed: Boolean,
    val radioActive: Boolean,
    val requestPlay: () -> Unit
)

internal class MusicAutoResumeController(
    private val coordinator: MusicAutoResumeCoordinator,
    private val nowMs: () -> Long,
    private val diagnosticSessionToken: () -> Long?,
    private val onReady: (String) -> Unit,
    private val onDiagnostic: (String) -> Unit,
    diagnosticHeartbeatMs: Long
) {
    private val logGate = ChangedOrHeartbeatGate(diagnosticHeartbeatMs)

    fun mark(packageName: String) {
        coordinator.mark(packageName, nowMs())
    }

    fun discard(packageName: String): Boolean = coordinator.cancel(packageName)

    fun evaluate(session: MusicAutoResumeSession?) {
        session ?: return
        val now = nowMs()
        val decision = coordinator.evaluate(
            packageName = session.packageName,
            playingOrBuffering = session.playingOrBuffering,
            playAllowed = session.playAllowed,
            nowMs = now
        )
        logDecision(session, decision, now)
        when (decision.action) {
            MusicAutoResumeCoordinator.Action.READY -> onReady(session.packageName)
            MusicAutoResumeCoordinator.Action.REQUEST_PLAY -> {
                coordinator.recordPlayDispatched(session.packageName, now)
                runCatching { session.requestPlay() }
            }
            MusicAutoResumeCoordinator.Action.WAIT,
            MusicAutoResumeCoordinator.Action.EXPIRED -> Unit
        }
    }

    fun expire(): List<String> {
        val now = nowMs()
        return coordinator.expire(now).onEach { packageName ->
            onDiagnostic(
                "MUSIC_AUTORESUME_END pkg=$packageName reason=expired elapsedMs=$now"
            )
        }
    }

    fun cancel(packageName: String, reason: String): Boolean {
        if (!coordinator.cancel(packageName)) return false
        onDiagnostic(
            "MUSIC_AUTORESUME_END pkg=$packageName reason=$reason elapsedMs=${nowMs()}"
        )
        return true
    }

    fun hasPendingRequests(): Boolean = coordinator.hasPendingRequests()

    fun clear() {
        coordinator.clear()
    }

    private fun logDecision(
        session: MusicAutoResumeSession,
        decision: MusicAutoResumeCoordinator.Decision,
        now: Long
    ) {
        val token = diagnosticSessionToken() ?: return
        val diagnostic = "pkg=${session.packageName} decision=${decision.action} " +
            "attempt=${decision.attempt} ageMs=${decision.ageMs} " +
            "isPlayingOrBuffering=${session.playingOrBuffering} " +
            "esRadioActiva=${session.radioActive}"
        val logDecision = logGate.evaluate("$token|$diagnostic", now)
        if (logDecision.shouldLog) {
            onDiagnostic(
                "MUSIC_AUTORESUME $diagnostic suppressed=${logDecision.suppressed}"
            )
        }
    }
}

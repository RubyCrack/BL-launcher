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
    private val windowMs: Long,
    private val retryIntervalMs: Long,
    private val maxAttempts: Int,
    private val nowMs: () -> Long,
    private val diagnosticSessionToken: () -> Long?,
    private val onReady: (String) -> Unit,
    private val onDiagnostic: (String) -> Unit,
    diagnosticHeartbeatMs: Long,
    private val onPlayError: (String, Throwable) -> Unit = { _, _ -> }
) {
    init {
        require(windowMs > 0L)
        require(retryIntervalMs > 0L)
        require(maxAttempts > 0)
    }

    private enum class Action {
        WAIT,
        REQUEST_PLAY,
        READY,
        EXPIRED
    }

    private data class Request(
        val markedAtMs: Long,
        val lastAttemptAtMs: Long? = null,
        val attempts: Int = 0
    )

    private val requests = mutableMapOf<String, Request>()
    private val logGate = ChangedOrHeartbeatGate(diagnosticHeartbeatMs)

    fun mark(packageName: String) {
        if (packageName.isBlank()) return
        requests.clear()
        requests[packageName] = Request(markedAtMs = nowMs())
    }

    fun discard(packageName: String): Boolean = requests.remove(packageName) != null

    fun evaluate(session: MusicAutoResumeSession?) {
        session ?: return
        val pkg = session.packageName.takeIf { it.isNotBlank() } ?: return
        val request = requests[pkg] ?: return
        val now = nowMs()
        val rawAgeMs = now - request.markedAtMs
        val ageMs = rawAgeMs.coerceAtLeast(0L)

        val action: Action
        val attempt: Int
        when {
            rawAgeMs !in 0L until windowMs -> {
                requests.remove(pkg)
                action = Action.EXPIRED
                attempt = request.attempts
            }
            session.playingOrBuffering -> {
                requests.remove(pkg)
                action = Action.READY
                attempt = request.attempts
            }
            !session.playAllowed || request.attempts >= maxAttempts -> {
                action = Action.WAIT
                attempt = request.attempts
            }
            request.lastAttemptAtMs?.let { (now - it) !in 0L until retryIntervalMs } ?: true -> {
                attempt = request.attempts + 1
                requests[pkg] = request.copy(lastAttemptAtMs = now, attempts = attempt)
                action = Action.REQUEST_PLAY
            }
            else -> {
                action = Action.WAIT
                attempt = request.attempts
            }
        }

        logDecision(session, action, attempt, ageMs, now)
        when (action) {
            Action.READY -> onReady(pkg)
            Action.REQUEST_PLAY -> try {
                session.requestPlay()
            } catch (error: Exception) {
                onPlayError(pkg, error)
            }
            Action.WAIT,
            Action.EXPIRED -> Unit
        }
    }

    fun expire(): List<String> {
        val now = nowMs()
        val expired = mutableListOf<String>()
        val hasDiagnosticSession = diagnosticSessionToken() != null
        val iterator = requests.entries.iterator()
        while (iterator.hasNext()) {
            val (packageName, request) = iterator.next()
            val ageMs = now - request.markedAtMs
            if (ageMs !in 0L until windowMs) {
                iterator.remove()
                expired.add(packageName)
                if (hasDiagnosticSession) {
                    onDiagnostic("MUSIC_AUTORESUME_END pkg=$packageName reason=expired ageMs=$ageMs")
                }
            }
        }
        return expired
    }

    fun cancel(packageName: String, reason: String): Boolean {
        val removed = requests.remove(packageName) ?: return false
        if (diagnosticSessionToken() != null) {
            val ageMs = (nowMs() - removed.markedAtMs).coerceAtLeast(0L)
            onDiagnostic("MUSIC_AUTORESUME_END pkg=$packageName reason=$reason ageMs=$ageMs")
        }
        return true
    }

    fun hasPendingRequests(): Boolean = requests.isNotEmpty()

    fun clear() {
        requests.clear()
    }

    private fun logDecision(
        session: MusicAutoResumeSession,
        action: Action,
        attempt: Int,
        ageMs: Long,
        now: Long
    ) {
        val token = diagnosticSessionToken() ?: return
        val diagnostic = "pkg=${session.packageName} decision=$action " +
            "attempt=$attempt ageMs=$ageMs " +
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

package com.ruben.launcherruby.features.music.session

import java.util.concurrent.ConcurrentHashMap

internal class MusicAutoResumeCoordinator(
    private val windowMs: Long,
    private val retryIntervalMs: Long,
    private val maxAttempts: Int
) {
    init {
        require(windowMs > 0L)
        require(retryIntervalMs > 0L)
        require(maxAttempts > 0)
    }

    enum class Action {
        WAIT,
        REQUEST_PLAY,
        READY,
        EXPIRED
    }

    data class Decision(
        val action: Action,
        val ageMs: Long = 0L,
        val attempt: Int = 0
    )

    private data class Request(
        val markedAtMs: Long,
        val lastAttemptAtMs: Long? = null,
        val attempts: Int = 0
    )

    private val requests = ConcurrentHashMap<String, Request>()

    fun mark(packageName: String, nowMs: Long) {
        if (packageName.isBlank()) return
        requests[packageName] = Request(markedAtMs = nowMs)
    }

    fun evaluate(
        packageName: String?,
        playingOrBuffering: Boolean,
        playAllowed: Boolean,
        nowMs: Long
    ): Decision {
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: return Decision(Action.WAIT)
        val request = requests[pkg] ?: return Decision(Action.WAIT)
        val ageMs = (nowMs - request.markedAtMs).coerceAtLeast(0L)

        if (ageMs >= windowMs) {
            requests.remove(pkg, request)
            return Decision(Action.EXPIRED, ageMs, request.attempts)
        }
        if (playingOrBuffering) {
            requests.remove(pkg, request)
            return Decision(Action.READY, ageMs, request.attempts)
        }
        if (!playAllowed || request.attempts >= maxAttempts) {
            return Decision(Action.WAIT, ageMs, request.attempts)
        }

        val retryDue = request.lastAttemptAtMs?.let { nowMs - it >= retryIntervalMs } ?: true
        return if (retryDue) {
            Decision(Action.REQUEST_PLAY, ageMs, request.attempts + 1)
        } else {
            Decision(Action.WAIT, ageMs, request.attempts)
        }
    }

    fun recordPlayDispatched(packageName: String, nowMs: Long) {
        requests.computeIfPresent(packageName) { _, request ->
            request.copy(lastAttemptAtMs = nowMs, attempts = request.attempts + 1)
        }
    }

    fun expire(nowMs: Long): List<String> {
        val expired = mutableListOf<String>()
        requests.forEach { (packageName, request) ->
            if (nowMs - request.markedAtMs >= windowMs && requests.remove(packageName, request)) {
                expired.add(packageName)
            }
        }
        return expired.sorted()
    }

    fun cancel(packageName: String): Boolean = requests.remove(packageName) != null

    fun clear() {
        requests.clear()
    }

    fun hasPendingRequests(): Boolean = requests.isNotEmpty()
}

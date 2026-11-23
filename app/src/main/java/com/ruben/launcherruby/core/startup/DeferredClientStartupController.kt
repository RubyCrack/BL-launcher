package com.ruben.launcherruby.core.startup

enum class DeferredClientStep(val reportName: String) {
    APP_REGISTRY("app_registry"),
    MEDIA_SOURCE("media_source"),
    RADIO("radio"),
    BLUETOOTH("bluetooth"),
    SYSTEM("system"),
    EXTERN_CAN("extern_can")
}

class DeferredClientStartupController(
    private val gate: DeferredStartupGate = DeferredStartupGate(),
    private val schedule: (Runnable, Long) -> Unit,
    private val execute: (DeferredClientStep) -> Unit,
    private val onMark: (DeferredClientStep, String) -> Unit,
    private val onCompleted: () -> Unit,
    private val isPowerAwake: () -> Boolean = { true }
) {
    private val lock = Any()
    private val pendingSteps = ArrayDeque(DeferredClientStep.values().asList())
    private val failedSteps = LinkedHashSet<DeferredClientStep>()
    private var remainingInitial = pendingSteps.size
    private var started = false
    private var paused = false
    private var scheduled = false
    private var completedNotified = false
    private var generation = 0L

    fun start(): Boolean {
        if (!gate.tryRelease()) return false
        val token = synchronized(lock) {
            started = true
            if (!isPowerAwake()) {
                paused = true
                return true
            }
            paused = false
            scheduled = true
            ++generation
        }
        scheduleStep(token, 0L)
        return true
    }

    fun pause() {
        synchronized(lock) {
            if (!started) return
            paused = true
            scheduled = false
            ++generation
        }
    }

    fun resumeIfPending() {
        if (!isPowerAwake()) return
        val token = synchronized(lock) {
            if (!started) return
            failedSteps.forEach { step -> if (step !in pendingSteps) pendingSteps.addLast(step) }
            failedSteps.clear()
            if (pendingSteps.isEmpty()) {
                paused = false
                return
            }
            if (scheduled && !paused) return
            paused = false
            scheduled = true
            ++generation
        }
        scheduleStep(token, 0L)
    }

    private fun scheduleStep(token: Long, delayMs: Long) {
        schedule(Runnable { runStep(token) }, delayMs)
    }

    private fun runStep(token: Long) {
        val step = synchronized(lock) {
            if (token != generation || paused) return
            if (!isPowerAwake()) {
                paused = true
                scheduled = false
                ++generation
                return
            }
            pendingSteps.removeFirstOrNull() ?: run {
                scheduled = false
                return
            }
        }
        onMark(step, "start")
        val succeeded = try {
            execute(step)
            onMark(step, "end")
            true
        } catch (error: Exception) {
            onMark(step, "failed:${error.javaClass.simpleName}")
            false
        }
        var shouldNotifyCompleted = false
        var nextToken: Long? = null
        synchronized(lock) {
            if (remainingInitial > 0) remainingInitial--
            if (!succeeded) failedSteps.add(step)
            if (remainingInitial == 0 && !completedNotified) {
                completedNotified = true
                shouldNotifyCompleted = true
            }
            if (token != generation) return@synchronized
            if (pendingSteps.isNotEmpty() && !paused && isPowerAwake()) {
                nextToken = ++generation
            } else {
                scheduled = false
                if (pendingSteps.isNotEmpty() && !paused) paused = true
            }
        }
        if (shouldNotifyCompleted) onCompleted()
        nextToken?.let { scheduleStep(it, CLIENT_DELAY_MS) }
    }

    private companion object {
        const val CLIENT_DELAY_MS = 150L
    }
}

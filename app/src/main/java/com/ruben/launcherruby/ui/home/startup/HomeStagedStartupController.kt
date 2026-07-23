package com.ruben.launcherruby.ui.home.startup

internal interface HomeStartupScheduler {
    fun postOnAnimation(runnable: Runnable, delayMs: Long = 0L)
    fun remove(runnable: Runnable)
    fun nowMs(): Long
}

internal enum class HomeStartupStage {
    ESSENTIALS,
    SECONDARY,
    PERMISSIONS,
    DECORATIVE
}

internal class HomeStagedStartupController(
    private val scheduler: HomeStartupScheduler,
    private val canRun: () -> Boolean,
    private val runEssentials: () -> Unit,
    private val runSecondary: (HomeSecondaryReleaseReason) -> Unit,
    private val runPermissions: () -> Unit,
    private val runDecorative: () -> Unit,
    private val onStageFailed: (HomeStartupStage, Throwable) -> Unit,
    private val onCompleted: () -> Unit
) {
    private enum class Pending {
        NONE,
        ESSENTIALS,
        WAITING_MAP,
        SECONDARY,
        PERMISSIONS,
        DECORATIVE,
        COMPLETE
    }

    private val gate = HomeSecondaryStartupGate()
    private var pending = Pending.NONE
    private var active = false
    private var destroyed = false
    private var releaseReason: HomeSecondaryReleaseReason? = null
    private var stagePosted = false
    private var stageNotBeforeMs = 0L
    private var timeoutPosted = false
    private var mapDeadlineMs: Long? = null
    private var mapSignalReceived = false

    val isSettled: Boolean
        get() = pending == Pending.COMPLETE

    private val timeoutRunnable = Runnable {
        timeoutPosted = false
        onMapSignal(HomeSecondaryReleaseReason.TIMEOUT)
    }

    private val essentialsRunnable = Runnable {
        stagePosted = false
        stageNotBeforeMs = 0L
        if (!canExecute()) return@Runnable
        runStage(HomeStartupStage.ESSENTIALS, runEssentials)
        val reason = gate.onEssentialsReady()
        if (reason == null) {
            pending = Pending.WAITING_MAP
        } else {
            releaseReason = reason
            pending = Pending.SECONDARY
            schedulePending()
        }
    }

    private val secondaryRunnable = Runnable {
        stagePosted = false
        stageNotBeforeMs = 0L
        if (!canExecute()) return@Runnable
        val reason = requireNotNull(releaseReason)
        runStage(HomeStartupStage.SECONDARY) { runSecondary(reason) }
        pending = Pending.PERMISSIONS
        schedulePending(STAGE_DELAY_MS)
    }

    private val permissionRunnable = Runnable {
        stagePosted = false
        stageNotBeforeMs = 0L
        if (!canExecute()) return@Runnable
        runStage(HomeStartupStage.PERMISSIONS, runPermissions)
        pending = Pending.DECORATIVE
        schedulePending(STAGE_DELAY_MS)
    }

    private val decorativeRunnable = Runnable {
        stagePosted = false
        stageNotBeforeMs = 0L
        if (!canExecute()) return@Runnable
        runStage(HomeStartupStage.DECORATIVE, runDecorative)
        pending = Pending.COMPLETE
        onCompleted()
    }

    fun onStarted() {
        activate()
    }

    fun onResumed() {
        activate()
    }

    fun onPaused() {
        deactivate()
    }

    fun onStopped() {
        deactivate()
    }

    fun onDestroyed() {
        destroyed = true
        active = false
        removeCallbacks()
    }

    fun onMapSubmitted() {
        if (destroyed || pending != Pending.NONE) return
        pending = Pending.ESSENTIALS
        mapDeadlineMs = scheduler.nowMs() + MAP_TIMEOUT_MS
        scheduleTimeoutIfNeeded()
        schedulePending()
    }

    fun onMapSignal(reason: HomeSecondaryReleaseReason) {
        if (destroyed || pending == Pending.COMPLETE) return
        mapSignalReceived = true
        scheduler.remove(timeoutRunnable)
        timeoutPosted = false
        val released = gate.onMapSignal(reason) ?: return
        releaseReason = released
        pending = Pending.SECONDARY
        schedulePending()
    }

    private fun activate() {
        if (destroyed) return
        active = true
        scheduleTimeoutIfNeeded()
        schedulePending()
    }

    private fun deactivate() {
        active = false
        removeCallbacks()
    }

    private fun scheduleTimeoutIfNeeded() {
        if (!active || destroyed || mapSignalReceived || timeoutPosted) return
        val deadline = mapDeadlineMs ?: return
        val remainingMs = (deadline - scheduler.nowMs()).coerceAtLeast(0L)
        timeoutPosted = true
        scheduler.postOnAnimation(timeoutRunnable, remainingMs)
    }

    private fun schedulePending(delayMs: Long? = null) {
        if (!active || destroyed || stagePosted) return
        if (delayMs != null) {
            stageNotBeforeMs = scheduler.nowMs() + delayMs
        }
        val runnable = when (pending) {
            Pending.ESSENTIALS -> essentialsRunnable
            Pending.SECONDARY -> secondaryRunnable
            Pending.PERMISSIONS -> permissionRunnable
            Pending.DECORATIVE -> decorativeRunnable
            else -> return
        }
        stagePosted = true
        val remainingMs = (stageNotBeforeMs - scheduler.nowMs()).coerceAtLeast(0L)
        scheduler.postOnAnimation(runnable, remainingMs)
    }

    private fun canExecute(): Boolean = active && !destroyed && canRun()

    private inline fun runStage(stage: HomeStartupStage, block: () -> Unit) {
        runCatching(block).onFailure { onStageFailed(stage, it) }
    }

    private fun removeCallbacks() {
        scheduler.remove(timeoutRunnable)
        scheduler.remove(essentialsRunnable)
        scheduler.remove(secondaryRunnable)
        scheduler.remove(permissionRunnable)
        scheduler.remove(decorativeRunnable)
        stagePosted = false
        timeoutPosted = false
    }

    private companion object {
        const val MAP_TIMEOUT_MS = 900L
        const val STAGE_DELAY_MS = 300L
    }
}

package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase

internal enum class HomeSecondaryReleaseReason(val reportName: String) {
    MAP_CONFIGURED("map_configured"),
    MAP_UNAVAILABLE("map_unavailable"),
    MAP_FAILED("map_failed"),
    TIMEOUT("timeout");

    companion object {
        fun fromMapPhase(phase: StartupMapPhase): HomeSecondaryReleaseReason? = when (phase) {
            StartupMapPhase.MAP_READY_CONFIGURED -> MAP_CONFIGURED
            StartupMapPhase.UNAVAILABLE -> MAP_UNAVAILABLE
            StartupMapPhase.FAILED -> MAP_FAILED
            else -> null
        }
    }
}

internal enum class HomeStartupPresentationOwner {
    SHELL,
    ESSENTIALS,
    DECORATIVE
}

internal enum class HomeThemeApplyReason {
    COLD_SHELL,
    COLD_DECORATIVE,
    REGULAR
}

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

    private var pending = Pending.NONE
    private var active = false
    private var destroyed = false
    private var releaseReason: HomeSecondaryReleaseReason? = null
    private var stageNotBeforeMs = 0L
    private var mapDeadlineMs: Long? = null
    private var stageGeneration = 0L
    private var timeoutGeneration = 0L
    private var stageRunnable: Runnable? = null
    private var timeoutRunnable: Runnable? = null

    val isSettled: Boolean
        get() = pending == Pending.COMPLETE

    val hasCompletedEssentials: Boolean
        get() = when (pending) {
            Pending.WAITING_MAP,
            Pending.SECONDARY,
            Pending.PERMISSIONS,
            Pending.DECORATIVE,
            Pending.COMPLETE -> true
            Pending.NONE,
            Pending.ESSENTIALS -> false
        }

    val hasCompletedSecondary: Boolean
        get() = when (pending) {
            Pending.PERMISSIONS,
            Pending.DECORATIVE,
            Pending.COMPLETE -> true
            Pending.NONE,
            Pending.ESSENTIALS,
            Pending.WAITING_MAP,
            Pending.SECONDARY -> false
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
        if (destroyed || releaseReason != null || isSettled) return
        releaseReason = reason
        cancelTimeout()
        if (pending == Pending.WAITING_MAP) {
            pending = Pending.SECONDARY
            schedulePending()
        }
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
        if (!active || destroyed || releaseReason != null || timeoutRunnable != null) return
        val deadline = mapDeadlineMs ?: return
        val remainingMs = (deadline - scheduler.nowMs()).coerceAtLeast(0L)
        val token = ++timeoutGeneration
        lateinit var runnable: Runnable
        runnable = Runnable {
            if (
                token != timeoutGeneration ||
                timeoutRunnable !== runnable ||
                !active ||
                destroyed ||
                releaseReason != null
            ) {
                return@Runnable
            }
            if (scheduler.nowMs() < deadline) {
                timeoutRunnable = null
                scheduleTimeoutIfNeeded()
                return@Runnable
            }
            timeoutRunnable = null
            onMapSignal(HomeSecondaryReleaseReason.TIMEOUT)
        }
        timeoutRunnable = runnable
        scheduler.postOnAnimation(runnable, remainingMs)
    }

    private fun schedulePending(delayMs: Long? = null) {
        if (!active || destroyed || stageRunnable != null) return
        val expectedPending = pending
        val stage = expectedPending.toStage() ?: return
        if (delayMs != null) {
            stageNotBeforeMs = scheduler.nowMs() + delayMs
        }
        val remainingMs = (stageNotBeforeMs - scheduler.nowMs()).coerceAtLeast(0L)
        val token = ++stageGeneration
        lateinit var runnable: Runnable
        runnable = Runnable {
            if (
                token != stageGeneration ||
                stageRunnable !== runnable ||
                pending != expectedPending
            ) {
                return@Runnable
            }
            if (!canExecute()) {
                stageRunnable = null
                return@Runnable
            }
            stageRunnable = null
            stageNotBeforeMs = 0L
            runPendingStage(expectedPending, stage)
        }
        stageRunnable = runnable
        scheduler.postOnAnimation(runnable, remainingMs)
    }

    private fun canExecute(): Boolean = active && !destroyed && canRun()

    private fun runPendingStage(pending: Pending, stage: HomeStartupStage) {
        when (pending) {
            Pending.ESSENTIALS -> {
                runStage(stage, runEssentials)
                if (releaseReason == null) {
                    this.pending = Pending.WAITING_MAP
                } else {
                    this.pending = Pending.SECONDARY
                    schedulePending()
                }
            }

            Pending.SECONDARY -> {
                val reason = requireNotNull(releaseReason)
                runStage(stage) { runSecondary(reason) }
                this.pending = Pending.PERMISSIONS
                schedulePending(STAGE_DELAY_MS)
            }

            Pending.PERMISSIONS -> {
                runStage(stage, runPermissions)
                this.pending = Pending.DECORATIVE
                schedulePending(STAGE_DELAY_MS)
            }

            Pending.DECORATIVE -> {
                runStage(stage, runDecorative)
                if (destroyed) return
                this.pending = Pending.COMPLETE
                onCompleted()
            }

            else -> Unit
        }
    }

    private inline fun runStage(stage: HomeStartupStage, block: () -> Unit) {
        try {
            block()
        } catch (error: Exception) {
            try {
                onStageFailed(stage, error)
            } catch (_: Exception) {
                // A recoverable reporting failure must not stop later startup stages.
            }
        }
    }

    private fun removeCallbacks() {
        cancelTimeout()
        cancelStage()
    }

    private fun cancelTimeout() {
        ++timeoutGeneration
        timeoutRunnable?.let(scheduler::remove)
        timeoutRunnable = null
    }

    private fun cancelStage() {
        ++stageGeneration
        stageRunnable?.let(scheduler::remove)
        stageRunnable = null
    }

    private fun Pending.toStage(): HomeStartupStage? = when (this) {
        Pending.ESSENTIALS -> HomeStartupStage.ESSENTIALS
        Pending.SECONDARY -> HomeStartupStage.SECONDARY
        Pending.PERMISSIONS -> HomeStartupStage.PERMISSIONS
        Pending.DECORATIVE -> HomeStartupStage.DECORATIVE
        else -> null
    }

    private companion object {
        const val MAP_TIMEOUT_MS = 900L
        const val STAGE_DELAY_MS = 300L
    }
}

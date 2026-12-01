package com.ruben.launcherruby.hardware.jancar.system

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

internal enum class OemCaptureResult { BUSY, REJECTED, START_TIMED_OUT, STOPPED, STOP_FAILED, INTERRUPTED }

internal data class OemCaptureStartAttempt(
    val result: Deferred<Boolean>,
    val cancelIfNotDispatched: () -> Boolean = { false }
)

private val oemLogcatCaptureBusy = AtomicBoolean(false)

/** An accepted remote START must be paired with STOP, including a late START callback. */
internal suspend fun captureOemLogcatFor(
    stopScope: CoroutineScope,
    durationMs: Long,
    startTimeoutMs: Long = 5_000L,
    start: suspend () -> OemCaptureStartAttempt,
    stop: suspend () -> OemCaptureResult,
    onStartAccepted: () -> Unit = {},
    onStartUncertain: () -> Unit = {},
    onLateStartRejected: () -> Unit = {},
    onStarted: () -> Unit = {},
    afterLateStop: suspend (OemCaptureResult) -> Unit = {},
    afterStop: suspend (OemCaptureResult) -> Unit = {}
): OemCaptureResult {
    if (!oemLogcatCaptureBusy.compareAndSet(false, true)) return OemCaptureResult.BUSY
    var pendingStop: Deferred<OemCaptureResult>? = null
    var pendingStartCleanup = false
    try {
        val attempt = start()
        val accepted = try {
            withTimeoutOrNull(startTimeoutMs) { attempt.result.await() }
        } catch (cancelled: CancellationException) {
            if (!attempt.cancelIfNotDispatched()) {
                pendingStartCleanup = true
                runCatching(onStartUncertain)
                stopAfterLateStart(stopScope, attempt.result, stop, afterLateStop, onLateStartRejected)
            }
            throw cancelled
        }
        if (accepted == null) {
            val cancelledBeforeDispatch = attempt.cancelIfNotDispatched()
            if (!cancelledBeforeDispatch) {
                pendingStartCleanup = true
                runCatching(onStartUncertain)
                stopAfterLateStart(stopScope, attempt.result, stop, afterLateStop, onLateStartRejected)
            }
            return if (cancelledBeforeDispatch) OemCaptureResult.REJECTED else OemCaptureResult.START_TIMED_OUT
        }
        if (!accepted) return OemCaptureResult.REJECTED
        var result = OemCaptureResult.STOP_FAILED
        try {
            onStartAccepted()
            currentCoroutineContext().ensureActive()
            onStarted()
            delay(durationMs)
        } finally {
            withContext(NonCancellable) {
                result = if (stopScope.isActive) {
                    val stopping = stopScope.async {
                        try {
                            stop()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            OemCaptureResult.STOP_FAILED
                        }
                    }
                    pendingStop = stopping
                    try {
                        withTimeoutOrNull(2_000L) { stopping.await() } ?: OemCaptureResult.STOP_FAILED
                    } catch (_: CancellationException) {
                        OemCaptureResult.STOP_FAILED
                    }
                } else {
                    runCatching { stop() }.getOrDefault(OemCaptureResult.STOP_FAILED)
                }
                afterStop(result)
            }
        }
        return result
    } finally {
        if (!pendingStartCleanup) {
            val stopping = pendingStop
            if (stopping == null) oemLogcatCaptureBusy.set(false)
            else stopping.invokeOnCompletion { oemLogcatCaptureBusy.set(false) }
        }
    }
}

private fun stopAfterLateStart(
    stopScope: CoroutineScope,
    startResult: Deferred<Boolean>,
    stop: suspend () -> OemCaptureResult,
    afterLateStop: suspend (OemCaptureResult) -> Unit,
    onLateStartRejected: () -> Unit
) {
    // shortcut: a wedged Binder keeps captures blocked; upgrade if OEM adds cancellable START.
    val cleanupScope = CoroutineScope(stopScope.coroutineContext.minusKey(Job) + SupervisorJob())
    cleanupScope.launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            if (runCatching { startResult.await() }.getOrDefault(false)) {
                val stopped = runCatching { withContext(NonCancellable) { stop() } }
                    .getOrDefault(OemCaptureResult.STOP_FAILED)
                runCatching { withContext(NonCancellable) { afterLateStop(stopped) } }
            } else {
                runCatching { withContext(NonCancellable) { onLateStartRejected() } }
            }
        } finally {
            oemLogcatCaptureBusy.set(false)
        }
    }
}

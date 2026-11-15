package com.ruben.launcherruby.hardware.jancar.system

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

internal enum class OemCaptureResult { BUSY, REJECTED, STOPPED, STOP_FAILED, INTERRUPTED }

private val oemLogcatCaptureBusy = AtomicBoolean(false)

/** An accepted remote START must be paired with STOP, including a late START callback. */
internal suspend fun captureOemLogcatFor(
    stopScope: CoroutineScope,
    durationMs: Long,
    start: suspend () -> Boolean,
    stop: suspend () -> OemCaptureResult,
    onStarted: () -> Unit = {},
    afterStop: suspend (OemCaptureResult) -> Unit = {}
): OemCaptureResult {
    if (!oemLogcatCaptureBusy.compareAndSet(false, true)) return OemCaptureResult.BUSY
    var pendingStop: Deferred<OemCaptureResult>? = null
    try {
        if (!start()) return OemCaptureResult.REJECTED
        var result = OemCaptureResult.STOP_FAILED
        try {
            onStarted()
            delay(durationMs)
        } finally {
            withContext(NonCancellable) {
                val stopping = stopScope.async { runCatching { stop() }.getOrDefault(OemCaptureResult.STOP_FAILED) }
                pendingStop = stopping
                result = withTimeoutOrNull(2_000L) { stopping.await() } ?: OemCaptureResult.STOP_FAILED
                afterStop(result)
            }
        }
        return result
    } finally {
        val stopping = pendingStop
        // A timed-out waiter cannot cancel a synchronous Binder call.
        if (stopping == null) oemLogcatCaptureBusy.set(false)
        else stopping.invokeOnCompletion { oemLogcatCaptureBusy.set(false) }
    }
}

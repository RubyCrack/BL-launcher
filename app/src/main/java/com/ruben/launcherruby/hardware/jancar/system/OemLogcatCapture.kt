package com.ruben.launcherruby.hardware.jancar.system

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

internal enum class OemCaptureResult { BUSY, REJECTED, STOPPED, STOP_FAILED }

private val oemLogcatCaptureBusy = AtomicBoolean(false)

/** An accepted remote START must be paired with STOP, including a late START callback. */
internal suspend fun captureOemLogcatFor(
    durationMs: Long,
    start: suspend () -> Boolean,
    stop: suspend () -> Boolean,
    afterStop: suspend (OemCaptureResult) -> Unit = {}
): OemCaptureResult {
    if (!oemLogcatCaptureBusy.compareAndSet(false, true)) return OemCaptureResult.BUSY
    try {
        if (!start()) return OemCaptureResult.REJECTED
        var result = OemCaptureResult.STOP_FAILED
        try {
            delay(durationMs)
        } finally {
            withContext(NonCancellable) {
                val stopped = runCatching { withTimeoutOrNull(2_000L) { stop() } ?: false }.getOrDefault(false)
                result = if (stopped) OemCaptureResult.STOPPED else OemCaptureResult.STOP_FAILED
                afterStop(result)
            }
        }
        return result
    } finally {
        oemLogcatCaptureBusy.set(false)
    }
}

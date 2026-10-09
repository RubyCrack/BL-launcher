package com.ruben.launcherruby.hardware.jancar.system

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class OemCaptureResult { REJECTED, STOPPED, STOP_FAILED }

/** An accepted remote START must be paired with STOP, including a late START callback. */
internal suspend fun captureOemLogcatFor(
    durationMs: Long,
    start: suspend () -> Boolean,
    stop: suspend () -> Boolean
): OemCaptureResult {
    if (!start()) return OemCaptureResult.REJECTED
    var stopped = false
    try {
        delay(durationMs)
    } finally {
        stopped = withContext(NonCancellable) {
            runCatching { withTimeoutOrNull(2_000L) { stop() } ?: false }.getOrDefault(false)
        }
    }
    return if (stopped) OemCaptureResult.STOPPED else OemCaptureResult.STOP_FAILED
}

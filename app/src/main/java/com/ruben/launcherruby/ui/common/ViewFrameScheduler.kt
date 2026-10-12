package com.ruben.launcherruby.ui.common

import android.os.SystemClock
import android.view.View

/** Coalesces redraw requests; each view still owns when its animation is allowed. */
internal class ViewFrameScheduler(
    private val view: View,
    private val intervalMs: Long,
    private val canRender: () -> Boolean
) {
    private val gate = FrameIntervalGate(intervalMs)
    private var nextFrameAtMs = 0L
    private val frame = Runnable { request() }

    fun request() {
        view.removeCallbacks(frame)
        if (!canRender()) return
        val nowMs = SystemClock.uptimeMillis()
        if (gate.shouldRun(nowMs)) {
            nextFrameAtMs = nowMs + intervalMs
            view.invalidate()
        } else {
            view.postDelayed(frame, (nextFrameAtMs - nowMs).coerceAtLeast(1L))
        }
    }

    fun cancel() {
        view.removeCallbacks(frame)
        gate.reset()
        nextFrameAtMs = 0L
    }
}

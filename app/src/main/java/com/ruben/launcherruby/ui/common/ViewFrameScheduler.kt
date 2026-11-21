package com.ruben.launcherruby.ui.common

import android.os.SystemClock
import android.view.View
import java.util.function.Consumer
import java.util.function.LongSupplier
import java.util.function.ObjLongConsumer

/** Coalesces redraw requests; null admits fresh data immediately with animations disabled by the view. */
internal class ViewFrameScheduler(
    private var intervalMs: Long?,
    private val canRender: () -> Boolean,
    private val clock: LongSupplier,
    private val invalidate: Runnable,
    private val postDelayed: ObjLongConsumer<Runnable>,
    private val removeCallbacks: Consumer<Runnable>,
) {
    // Primitive SAMs avoid boxing uptime/delay on every animation request.
    constructor(view: View, intervalMs: Long?, canRender: () -> Boolean) : this(
        intervalMs, canRender, LongSupplier { SystemClock.uptimeMillis() }, Runnable { view.invalidate() },
        ObjLongConsumer { task, delay -> view.postDelayed(task, delay) }, Consumer { view.removeCallbacks(it) },
    )

    private val gate = FrameIntervalGate(intervalMs ?: 1L)
    private var pendingDeadline = Long.MIN_VALUE
    private val frame = Runnable {
        pendingDeadline = Long.MIN_VALUE
        request()
    }

    fun request() {
        if (!canRender()) {
            cancelPending()
            return
        }
        val nowMs = clock.asLong
        if (intervalMs == null) gate.reset()
        if (gate.shouldRun(nowMs)) {
            cancelPending()
            invalidate.run()
        } else {
            val delay = gate.delayUntilNextFrame(nowMs)
            val deadline = nowMs + delay
            if (pendingDeadline == deadline) return
            cancelPending()
            pendingDeadline = deadline
            postDelayed.accept(frame, delay)
        }
    }

    fun cancel() {
        cancelPending()
        gate.reset()
    }

    private fun cancelPending() {
        if (pendingDeadline == Long.MIN_VALUE) return
        pendingDeadline = Long.MIN_VALUE
        removeCallbacks.accept(frame)
    }

    fun updateInterval(intervalMs: Long?) {
        if (this.intervalMs == intervalMs) return
        if (intervalMs != null) gate.updateInterval(intervalMs) else gate.reset()
        this.intervalMs = intervalMs
        if (pendingDeadline != Long.MIN_VALUE) request()
    }
}

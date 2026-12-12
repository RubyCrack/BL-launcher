package com.ruben.launcherruby.ui.common

import android.os.SystemClock

internal object MusicFrameCadence {
    const val FOREGROUND_INTERVAL_MS = 50L
    const val SLOW_BACKGROUND_INTERVAL_MS = 2 * FOREGROUND_INTERVAL_MS

    // Keep independently started effects on the same uptime boundaries.
    fun delayMs(intervalMs: Long, nowMs: Long = SystemClock.uptimeMillis()): Long {
        val delay = intervalMs - nowMs % intervalMs
        return if (delay < 4L) delay + intervalMs else delay
    }
}

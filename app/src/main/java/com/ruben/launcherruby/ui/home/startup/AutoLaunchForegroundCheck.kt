package com.ruben.launcherruby.ui.home.startup

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.ruben.launcherruby.core.time.ClockSanity

/** Usage is sampled at launch/return boundaries, never polled in the background. */
internal object AutoLaunchForegroundCheck {
    private const val MAX_CHECK_WINDOW_MS = 120_000L

    /** null means usage access/data is unavailable, rather than a known foreground change. */
    @Suppress("DEPRECATION")
    fun stayedInPackage(
        context: Context,
        expectedPackage: String,
        sinceEpochMs: Long,
        sinceElapsedMs: Long? = null,
        nowEpochMs: () -> Long = System::currentTimeMillis,
        nowElapsedMs: () -> Long = SystemClock::elapsedRealtime
    ): Boolean? = runCatching {
        val now = nowEpochMs()
        if (ClockSanity.isImplausible(now) || ClockSanity.isImplausible(sinceEpochMs) || now < sinceEpochMs) {
            return null
        }
        val elapsedWithinBounds = if (sinceElapsedMs != null) {
            val nowElapsed = nowElapsedMs()
            val drift = ClockSanity.driftMs(ClockSanity.Baseline(sinceEpochMs, sinceElapsedMs), now, nowElapsed)
            if (ClockSanity.isJump(drift)) return null
            nowElapsed - sinceElapsedMs in 0L..MAX_CHECK_WINDOW_MS
        } else {
            now - sinceEpochMs in 0L..MAX_CHECK_WINDOW_MS
        }
        if (!elapsedWithinBounds) return false
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        if (ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) != AppOpsManager.MODE_ALLOWED) return null
        val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usage.queryEvents(sinceEpochMs, now + 1) ?: return null
        permitsContinuation(context.packageName, expectedPackage, events)
    }.getOrNull()

    @Suppress("DEPRECATION")
    internal fun permitsContinuation(homePackage: String, expectedPackage: String, events: UsageEvents): Boolean {
        var seenTarget = false
        val activeTargetActivities = HashSet<String>()
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            if (!events.getNextEvent(event)) return false
            when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    if (event.packageName == homePackage && !seenTarget) continue
                    if (event.packageName != expectedPackage) return false
                    seenTarget = true
                    activeTargetActivities.add(event.className.orEmpty())
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND ->
                    if (event.packageName == expectedPackage) {
                        activeTargetActivities.remove(event.className.orEmpty())
                    }
            }
        }
        return activeTargetActivities.isNotEmpty()
    }
}

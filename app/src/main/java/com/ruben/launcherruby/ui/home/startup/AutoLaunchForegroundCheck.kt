package com.ruben.launcherruby.ui.home.startup

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process

/** Usage is sampled at launch/return boundaries, never polled in the background. */
internal object AutoLaunchForegroundCheck {
    /** null means usage access/data is unavailable, rather than a known foreground change. */
    @Suppress("DEPRECATION")
    fun stayedInPackage(context: Context, expectedPackage: String, sinceEpochMs: Long): Boolean? = runCatching {
        val now = System.currentTimeMillis()
        if (now - sinceEpochMs !in 0L..120_000L) return false
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        if (ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) != AppOpsManager.MODE_ALLOWED) return null
        val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usage.queryEvents(sinceEpochMs, now + 1) ?: return null
        val packages = sequence {
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) yield(event.packageName)
            }
        }
        permitsContinuation(context.packageName, expectedPackage, packages)
    }.getOrNull()

    internal fun permitsContinuation(homePackage: String, expectedPackage: String, packages: Sequence<String>): Boolean {
        var seenFirstApp = false
        for (pkg in packages) {
            if (pkg == homePackage && !seenFirstApp) continue
            if (pkg != expectedPackage) return false
            seenFirstApp = true
        }
        return seenFirstApp
    }
}

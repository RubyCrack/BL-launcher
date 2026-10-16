package com.ruben.launcherruby.ui.home.startup

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process

/** Reads usage only once, before the delayed second launch; missing access cancels that launch. */
internal object AutoLaunchForegroundCheck {
    @Suppress("DEPRECATION")
    fun stillInPackage(context: Context, expectedPackage: String, sinceEpochMs: Long): Boolean = runCatching {
        val now = System.currentTimeMillis()
        if (now - sinceEpochMs !in 0L..60_000L) return false
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        if (ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) != AppOpsManager.MODE_ALLOWED) return false
        val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usage.queryEvents(sinceEpochMs, now + 1) ?: return false
        val packages = sequence {
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) yield(event.packageName)
            }
        }
        permitsContinuation(context.packageName, expectedPackage, packages)
    }.getOrDefault(false)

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

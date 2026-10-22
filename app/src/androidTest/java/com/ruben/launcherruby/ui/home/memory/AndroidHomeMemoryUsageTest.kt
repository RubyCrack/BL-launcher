package com.ruben.launcherruby.ui.home.memory

import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidHomeMemoryUsageTest {
    @Test fun emptyLaterIntervalCannotOverwriteRecentUsageAndMakeAnAppEligible() {
        val recent = "com.example.recent"
        val stale = "com.example.stale"
        val backend = backend {
            listOf(
                usage(recent, NOW - 86_400_000L, NOW - 30_000L, NOW - 60_000L),
                usage(recent, NOW - 30_000L, NOW, 0L),
                usage(stale, NOW - 86_400_000L, NOW, NOW - 7_200_000L)
            )
        }
        val history = backend.lastUsedByPackage(NOW - 3_600_000L, NOW).orEmpty()
        assertEquals(NOW - 60_000L, history[recent])
        val evaluation = HomeMemoryOptimizationPolicy.evaluate(MemoryEvaluationContext(
            applications = listOf(recent, stale).associateWith { ApplicationSnapshot(it, false, false, true) },
            lastUsedByPackage = history,
            nowEpochMs = NOW,
            inactivityThresholdMs = 3_600_000L,
            mode = MemoryDiscoveryMode.LIMITED_COMPATIBILITY
        ))
        assertEquals(setOf(stale), evaluation.candidates)
        assertEquals(MemoryExclusionReason.RECENTLY_USED, evaluation.exclusions[recent])
    }

    @Test fun unreadablePlatformHistoryRemainsEmpty() {
        assertEquals(emptyMap<String, Long>(), backend { null }.lastUsedByPackage(NOW - 3_600_000L, NOW))
    }

    // Only the usage IPC is replaced; aggregation runs in Android's real UsageStatsManager.
    private fun backend(history: () -> List<UsageStats>?): AndroidHomeMemoryOptimizationBackend {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val serviceType = Class.forName("android.app.usage.IUsageStatsManager")
        val sliceType = Class.forName("android.content.pm.ParceledListSlice")
        val service = Proxy.newProxyInstance(serviceType.classLoader, arrayOf(serviceType)) { _, method, args ->
            check(method.name == "queryUsageStats") { "Unexpected usage IPC: ${method.name}" }
            assertEquals(UsageStatsManager.INTERVAL_BEST, args!![0])
            assertEquals(NOW - 3_600_000L, args[1])
            assertEquals(NOW, args[2])
            history()?.let { sliceType.getConstructor(List::class.java).newInstance(it) }
        }
        val manager = context.createConfigurationContext(android.content.res.Configuration())
            .getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        UsageStatsManager::class.java.getDeclaredField("mService").apply { isAccessible = true }
            .set(manager, service)
        return AndroidHomeMemoryOptimizationBackend(object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSystemService(name: String): Any? =
                if (name == USAGE_STATS_SERVICE) manager else super.getSystemService(name)
        })
    }

    private fun usage(packageName: String, begin: Long, end: Long, lastUsed: Long): UsageStats {
        // Android 9 hides the empty constructor; populate a test record without calling it.
        val unsafeType = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeType.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return (unsafeType.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, UsageStats::class.java) as UsageStats).apply {
            for ((field, value) in mapOf("mPackageName" to packageName, "mBeginTimeStamp" to begin,
                "mEndTimeStamp" to end, "mLastTimeUsed" to lastUsed)) {
                UsageStats::class.java.getDeclaredField(field).apply { isAccessible = true }.set(this, value)
            }
        }
    }

    private companion object {
        const val NOW = 1_791_547_200_000L
    }
}

package com.ruben.launcherruby.ui.home.startup

import android.app.AppOpsManager
import android.app.Application
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowUsageStatsManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AutoLaunchForegroundCheckTest {
    @After fun tearDown() {
        ShadowUsageStatsManager.reset()
    }

    @Suppress("DEPRECATION")
    private fun permits(vararg packages: String): Boolean {
        ShadowUsageStatsManager.reset()
        val usage = RuntimeEnvironment.getApplication().getSystemService(UsageStatsManager::class.java)
        packages.forEachIndexed { index, pkg ->
            shadowOf(usage).addEvent(pkg, 1L + index, Event.MOVE_TO_FOREGROUND)
        }
        return AutoLaunchForegroundCheck.permitsContinuation("home", "player", usage.queryEvents(0L, 100L))
    }

    @Test fun expectedFirstAppCanKeepTheSequence() {
        assertTrue(permits("home", "player"))
        assertTrue(permits("player", "player"))
    }

    @Test fun missingOrInterveningAppsCancelTheSequence() {
        assertFalse(permits())
        assertFalse(permits("home"))
        assertFalse(permits("home", "player", "browser"))
        assertFalse(permits("player", "browser", "player"))
        assertFalse(permits("player", "home"))
    }

    @Suppress("DEPRECATION")
    @Test fun backgroundWithoutAnotherForegroundStopsReturnUntilPlayerResumes() {
        val app = RuntimeEnvironment.getApplication()
        val usage = app.getSystemService(UsageStatsManager::class.java)
        val ops = mockk<AppOpsManager>()
        val context = mockk<Context> {
            every { packageName } returns "home"
            every { getSystemService(Context.APP_OPS_SERVICE) } returns ops
            every { getSystemService(Context.USAGE_STATS_SERVICE) } returns usage
        }
        every { ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, any(), "home") } returns AppOpsManager.MODE_ALLOWED
        val since = 1_750_000_000_000L
        fun allowed() = AutoLaunchForegroundCheck.stayedInPackage(context, "player", since, nowEpochMs = { since + 100 })
        val events = shadowOf(usage)
        events.addEvent("player", since + 1, Event.MOVE_TO_FOREGROUND)
        events.addEvent("home", since + 2, Event.MOVE_TO_BACKGROUND)
        assertEquals(true, allowed())
        events.addEvent("player", since + 3, Event.MOVE_TO_BACKGROUND)
        assertEquals(false, allowed())
        events.addEvent("player", since + 4, Event.MOVE_TO_FOREGROUND)
        assertEquals(true, allowed())
        events.addEvent("zlink", since + 5, Event.MOVE_TO_FOREGROUND)
        events.addEvent("player", since + 6, Event.MOVE_TO_FOREGROUND)
        assertEquals(false, allowed())
    }

    @Suppress("DEPRECATION")
    @Test fun overlappingIntraPackageActivitiesKeepTargetInForeground() {
        val usage = RuntimeEnvironment.getApplication().getSystemService(UsageStatsManager::class.java)
        val events = shadowOf(usage)
        val start = 1_750_000_000_000L
        fun add(ts: Long, type: Int, className: String) {
            events.addEvent(
                ShadowUsageStatsManager.EventBuilder.buildEvent()
                    .setPackage("player")
                    .setTimeStamp(ts)
                    .setEventType(type)
                    .setClass(className)
                    .build()
            )
        }
        add(start + 1, Event.MOVE_TO_FOREGROUND, "player.SplashActivity")
        add(start + 2, Event.MOVE_TO_FOREGROUND, "player.MainActivity")
        add(start + 3, Event.MOVE_TO_BACKGROUND, "player.SplashActivity")
        assertTrue(AutoLaunchForegroundCheck.permitsContinuation("home", "player", usage.queryEvents(start, start + 10)))

        add(start + 4, Event.MOVE_TO_BACKGROUND, "player.MainActivity")
        assertFalse(AutoLaunchForegroundCheck.permitsContinuation("home", "player", usage.queryEvents(start, start + 10)))
    }

    @Test fun wallClockJumpsAndImplausibleTimestampsReturnNullUnknown() {
        val context = mockk<Context>(relaxed = true)
        val plausible = 1_750_000_000_000L
        val gnss2018 = 1_527_984_000_000L

        assertNull(
            AutoLaunchForegroundCheck.stayedInPackage(
                context = context,
                expectedPackage = "player",
                sinceEpochMs = plausible,
                sinceElapsedMs = 1_000L,
                nowEpochMs = { gnss2018 },
                nowElapsedMs = { 5_000L }
            )
        )
        assertNull(
            AutoLaunchForegroundCheck.stayedInPackage(
                context = context,
                expectedPackage = "player",
                sinceEpochMs = gnss2018,
                sinceElapsedMs = 1_000L,
                nowEpochMs = { plausible },
                nowElapsedMs = { 5_000L }
            )
        )
        assertNull(
            AutoLaunchForegroundCheck.stayedInPackage(
                context = context,
                expectedPackage = "player",
                sinceEpochMs = plausible + 10_000L,
                sinceElapsedMs = 1_000L,
                nowEpochMs = { plausible },
                nowElapsedMs = { 5_000L }
            )
        )
    }

    @Test fun elapsedBoundsSurviveSmallNtpShiftRejectClockJumpAndExpiredWindow() {
        val ops = mockk<AppOpsManager>()
        val usage = mockk<UsageStatsManager>()
        val context = mockk<Context> {
            every { packageName } returns "home"
            every { getSystemService(Context.APP_OPS_SERVICE) } returns ops
            every { getSystemService(Context.USAGE_STATS_SERVICE) } returns usage
        }
        every { ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, any(), "home") } returns AppOpsManager.MODE_ALLOWED
        every { usage.queryEvents(any(), any()) } returns null

        val sinceEpoch = 1_750_000_000_000L
        // Large forward clock jump (+500s > ClockSanity tolerance) returns null without querying corrupt UsageStats range.
        assertNull(
            AutoLaunchForegroundCheck.stayedInPackage(
                context = context,
                expectedPackage = "player",
                sinceEpochMs = sinceEpoch,
                sinceElapsedMs = 1_000L,
                nowEpochMs = { sinceEpoch + 500_000L },
                nowElapsedMs = { 61_000L }
            )
        )
        verify(exactly = 0) { usage.queryEvents(any(), any()) }

        // Small NTP drift (+30s within 60s tolerance) + elapsed 100s still checks UsageStats even when raw wall delta > 120s.
        assertNull(
            AutoLaunchForegroundCheck.stayedInPackage(
                context = context,
                expectedPackage = "player",
                sinceEpochMs = sinceEpoch,
                sinceElapsedMs = 1_000L,
                nowEpochMs = { sinceEpoch + 130_000L },
                nowElapsedMs = { 101_000L }
            )
        )
        verify(exactly = 1) { usage.queryEvents(sinceEpoch, sinceEpoch + 130_001L) }

        // Elapsed monotonic time exceeded 120s -> returns false without querying UsageStats.
        assertEquals(
            false,
            AutoLaunchForegroundCheck.stayedInPackage(
                context = context,
                expectedPackage = "player",
                sinceEpochMs = sinceEpoch,
                sinceElapsedMs = 1_000L,
                nowEpochMs = { sinceEpoch + 125_000L },
                nowElapsedMs = { 122_000L }
            )
        )
        verify(exactly = 1) { usage.queryEvents(any(), any()) }
    }
}

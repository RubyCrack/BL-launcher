package com.ruben.launcherruby.ui.home.startup

import android.app.AppOpsManager
import android.app.Application
import android.app.usage.UsageStatsManager
import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AutoLaunchForegroundCheckTest {
    private fun permits(vararg packages: String) =
        AutoLaunchForegroundCheck.permitsContinuation("home", "player", packages.asSequence())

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

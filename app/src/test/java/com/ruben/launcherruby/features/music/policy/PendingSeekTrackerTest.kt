package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PendingSeekTrackerTest {

    @Test fun keepsTargetUntilSessionConfirmsIt() {
        val tracker = PendingSeekTracker(timeoutMs = 2_500L, toleranceMs = 1_500L)
        tracker.start(targetMs = 30_000L, nowMs = 1_000L)

        assertEquals(30_000L, tracker.displayOverride(actualPositionMs = 10_000L, nowMs = 2_000L))
        assertNull(tracker.displayOverride(actualPositionMs = 29_000L, nowMs = 2_100L))
    }

    @Test fun timeoutReleasesUnconfirmedTarget() {
        val tracker = PendingSeekTracker(timeoutMs = 2_500L, toleranceMs = 1_500L)
        tracker.start(targetMs = 30_000L, nowMs = 1_000L)

        assertNull(tracker.displayOverride(actualPositionMs = 10_000L, nowMs = 3_500L))
    }

    @Test fun negativeClockDelta_resetsTarget() {
        val tracker = PendingSeekTracker(timeoutMs = 2_500L, toleranceMs = 1_500L)
        tracker.start(targetMs = 30_000L, nowMs = 5_000L)

        assertNull(tracker.displayOverride(actualPositionMs = 10_000L, nowMs = 4_999L))
        assertNull(tracker.displayOverride(actualPositionMs = 10_000L, nowMs = 5_100L))
    }
}

package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioSeekTrackerTest {

    @Test fun seekRemainsActiveWhileFrequencyIsUnchanged() {
        val tracker = RadioSeekTracker(timeoutMs = 3_000L)
        tracker.start(100300, nowMs = 1_000L)

        assertTrue(tracker.update(100300, nowMs = 2_500L))
    }

    @Test fun frequencyChange_completesSeek() {
        val tracker = RadioSeekTracker(timeoutMs = 3_000L)
        tracker.start(100300, nowMs = 1_000L)

        assertFalse(tracker.update(101700, nowMs = 2_000L))
    }

    @Test fun timeout_completesSeekWithoutFrequencyChange() {
        val tracker = RadioSeekTracker(timeoutMs = 3_000L)
        tracker.start(100300, nowMs = 1_000L)

        assertFalse(tracker.update(100300, nowMs = 4_000L))
    }

    @Test fun negativeClockDelta_resetsSeek() {
        val tracker = RadioSeekTracker(timeoutMs = 3_000L)
        tracker.start(100300, nowMs = 5_000L)

        assertFalse(tracker.update(100300, nowMs = 4_999L))
        assertFalse(tracker.update(100300, nowMs = 5_100L))
    }
}

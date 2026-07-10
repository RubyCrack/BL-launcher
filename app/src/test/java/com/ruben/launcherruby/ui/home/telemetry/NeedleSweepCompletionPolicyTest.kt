package com.ruben.launcherruby.ui.home.telemetry

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeedleSweepCompletionPolicyTest {

    @Test
    fun cancelledSweepDoesNotApplyFinalTelemetry() {
        assertFalse(
            NeedleSweepCompletionPolicy.shouldApplyFinalTelemetry(
                wasCancelled = true,
                hostDestroyed = false
            )
        )
    }

    @Test
    fun destroyedHostDoesNotApplyFinalTelemetry() {
        assertFalse(
            NeedleSweepCompletionPolicy.shouldApplyFinalTelemetry(
                wasCancelled = false,
                hostDestroyed = true
            )
        )
    }

    @Test
    fun completedSweepAppliesFinalTelemetryWhileHostIsAlive() {
        assertTrue(
            NeedleSweepCompletionPolicy.shouldApplyFinalTelemetry(
                wasCancelled = false,
                hostDestroyed = false
            )
        )
    }
}

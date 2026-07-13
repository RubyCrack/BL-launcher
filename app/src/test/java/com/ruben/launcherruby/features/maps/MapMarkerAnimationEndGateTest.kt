package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapMarkerAnimationEndGateTest {
    @Test
    fun endAfterCancelDoesNotCommitCancelledTarget() {
        val gate = MapMarkerAnimationEndGate()

        gate.onAnimationCancelled()

        assertFalse(gate.shouldCommitTargetOnEnd())
    }

    @Test
    fun normalEndAfterCancelledSequenceCommitsNextTarget() {
        val gate = MapMarkerAnimationEndGate()
        gate.onAnimationCancelled()
        gate.shouldCommitTargetOnEnd()

        assertTrue(gate.shouldCommitTargetOnEnd())
    }
}

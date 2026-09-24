package com.ruben.launcherruby.core.safety

import org.junit.Assert.assertEquals
import org.junit.Test

class DrivingActionPolicyTest {
    @Test
    fun movingSampleWinsOverStoppedSample() {
        val result = DrivingActionPolicy.classify(
            vehicle = SpeedSample(48, 9_000L),
            gps = SpeedSample(0, 9_500L),
            nowMs = 10_000L
        )

        assertEquals(DrivingState.MOVING, result)
    }

    @Test
    fun expiredVehicleSampleDoesNotOverrideFreshStoppedGps() {
        val result = DrivingActionPolicy.classify(
            vehicle = SpeedSample(48, 4_000L),
            gps = SpeedSample(0, 9_500L),
            nowMs = 10_000L
        )

        assertEquals(DrivingState.STOPPED, result)
    }

    @Test
    fun missingExpiredOrFutureSamplesAreUnknown() {
        assertEquals(DrivingState.UNKNOWN, DrivingActionPolicy.classify(null, null, 10_000L))
        assertEquals(
            DrivingState.UNKNOWN,
            DrivingActionPolicy.classify(SpeedSample(0, 4_000L), SpeedSample(0, 10_001L), 10_000L)
        )
    }

    @Test
    fun aFreshTwoKmhSampleIsTreatedAsStopped() {
        assertEquals(
            DrivingState.STOPPED,
            DrivingActionPolicy.classify(SpeedSample(2, 9_000L), null, 10_000L)
        )
    }
}

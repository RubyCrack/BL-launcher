package com.ruben.launcherruby.core.safety

import org.junit.Assert.assertEquals
import org.junit.Test

class DrivingActionSignalsTest {
    @Test fun olderAndDuplicateGpsCannotReplaceTheLatestSpeed() {
        val field = DrivingActionSignals.javaClass.getDeclaredField("gps").apply { isAccessible = true }
        val saved = field.get(DrivingActionSignals)
        try {
            field.set(DrivingActionSignals, null)
            DrivingActionSignals.updateGps(36, 9_000L)
            DrivingActionSignals.updateGps(36, 9_500L)
            DrivingActionSignals.updateGps(0, 9_200L)
            DrivingActionSignals.updateGps(0, 9_500L)
            assertEquals(SpeedSample(36, 9_500L), field.get(DrivingActionSignals))
            DrivingActionSignals.updateGps(0, 9_600L)
            assertEquals(SpeedSample(0, 9_600L), field.get(DrivingActionSignals))
        } finally { field.set(DrivingActionSignals, saved) }
    }
}

package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.thermal.ThermalLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MiniEqualizerMotionPolicyTest {
    private fun interval(resumed: Boolean = true, startup: Boolean = true,
                         ambient: Boolean = true, level: ThermalLevel = ThermalLevel.NORMAL,
                         speed: Boolean = false, reverse: Boolean = false, paired: Boolean = false) =
        MiniEqualizerMotionPolicy.intervalMs(resumed, startup, ambient, level, speed, reverse, paired)

    @Test fun offAndLowAmbientFreezeIndicator() { assertNull(interval(ambient = false)) }
    @Test fun hotFreezesAndWarmThrottles() {
        assertNull(interval(level = ThermalLevel.HOT))
        assertEquals(50L, interval(level = ThermalLevel.WARM))
        assertEquals(33L, interval())
    }
    @Test fun pausedAndStartupShellStayStill() {
        assertNull(interval(resumed = false))
        assertNull(interval(startup = false))
    }

    @Test fun pairedEffectsShareAFrameBudgetWithoutOverridingHotOrPause() {
        assertEquals(50L, interval(paired = true))
        assertNull(interval(level = ThermalLevel.HOT, paired = true))
        assertNull(interval(resumed = false, paired = true))
    }
    @Test fun drivingAndReverseSuppressMotion() {
        assertNull(interval(speed = true))
        assertNull(interval(reverse = true))
    }
}

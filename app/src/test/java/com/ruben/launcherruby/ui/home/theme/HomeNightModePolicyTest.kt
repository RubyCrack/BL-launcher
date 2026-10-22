package com.ruben.launcherruby.ui.home.theme

import com.ruben.launcherruby.core.theme.NightModePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNightModePolicyTest {

    @Test
    fun wrappedScheduleTreatsLateAndEarlyHoursAsNight() {
        assertTrue(NightModePolicy.isScheduledNight(23, 21, 7))
        assertTrue(NightModePolicy.isScheduledNight(6, 21, 7))
        assertFalse(NightModePolicy.isScheduledNight(12, 21, 7))
    }

    @Test
    fun daytimeScheduleIncludesStartAndExcludesEnd() {
        assertTrue(NightModePolicy.isScheduledNight(7, 7, 21))
        assertTrue(NightModePolicy.isScheduledNight(20, 7, 21))
        assertFalse(NightModePolicy.isScheduledNight(21, 7, 21))
    }

    @Test
    fun equalScheduleHoursMeanNightAllDay() {
        assertTrue(NightModePolicy.isScheduledNight(0, 7, 7))
        assertTrue(NightModePolicy.isScheduledNight(12, 7, 7))
        assertTrue(NightModePolicy.isScheduledNight(23, 7, 7))
    }

    @Test
    fun scheduleClampsHoursToTheSupportedDay() {
        assertTrue(NightModePolicy.isScheduledNight(-1, 21, 7))
        assertTrue(NightModePolicy.isScheduledNight(24, 21, 7))
        assertTrue(NightModePolicy.isScheduledNight(12, -1, 24))
        assertFalse(NightModePolicy.isScheduledNight(23, -1, 24))
    }

    @Test
    fun modeAlphaMatchesCurrentIndicatorValues() {
        assertEquals(1f, NightModePolicy.modeAlpha("on"))
        assertEquals(0.4f, NightModePolicy.modeAlpha("off"))
        assertEquals(0.75f, NightModePolicy.modeAlpha("auto"))
        assertEquals(0.75f, NightModePolicy.modeAlpha("gps"))
    }
}

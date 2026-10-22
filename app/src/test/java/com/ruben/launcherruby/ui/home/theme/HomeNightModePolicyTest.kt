package com.ruben.launcherruby.ui.home.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNightModePolicyTest {

    @Test
    fun wrappedScheduleTreatsLateAndEarlyHoursAsNight() {
        assertTrue(HomeNightModePolicy.isScheduledNight(23, 21, 7))
        assertTrue(HomeNightModePolicy.isScheduledNight(6, 21, 7))
        assertFalse(HomeNightModePolicy.isScheduledNight(12, 21, 7))
    }

    @Test
    fun daytimeScheduleIncludesStartAndExcludesEnd() {
        assertTrue(HomeNightModePolicy.isScheduledNight(7, 7, 21))
        assertTrue(HomeNightModePolicy.isScheduledNight(20, 7, 21))
        assertFalse(HomeNightModePolicy.isScheduledNight(21, 7, 21))
    }

    @Test
    fun equalScheduleHoursMeanNightAllDay() {
        assertTrue(HomeNightModePolicy.isScheduledNight(0, 7, 7))
        assertTrue(HomeNightModePolicy.isScheduledNight(12, 7, 7))
        assertTrue(HomeNightModePolicy.isScheduledNight(23, 7, 7))
    }

    @Test
    fun scheduleClampsHoursToTheSupportedDay() {
        assertTrue(HomeNightModePolicy.isScheduledNight(-1, 21, 7))
        assertTrue(HomeNightModePolicy.isScheduledNight(24, 21, 7))
        assertTrue(HomeNightModePolicy.isScheduledNight(12, -1, 24))
        assertFalse(HomeNightModePolicy.isScheduledNight(23, -1, 24))
    }

    @Test
    fun modeAlphaMatchesCurrentIndicatorValues() {
        assertEquals(1f, HomeNightModePolicy.modeAlpha("on"))
        assertEquals(0.4f, HomeNightModePolicy.modeAlpha("off"))
        assertEquals(0.75f, HomeNightModePolicy.modeAlpha("auto"))
        assertEquals(0.75f, HomeNightModePolicy.modeAlpha("gps"))
    }
}

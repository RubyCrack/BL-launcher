package com.ruben.launcherruby.ui.home.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeNightModePolicyTest {

    @Test
    fun forcedModesOverrideScheduleAndSolarResult() {
        assertTrue(HomeNightModePolicy.isNight("on", 12, 21, 7, false))
        assertFalse(HomeNightModePolicy.isNight("off", 23, 21, 7, true))
    }

    @Test
    fun gpsUsesSolarResultAndFallsBackToSchedule() {
        assertTrue(HomeNightModePolicy.isNight("gps", 12, 21, 7, true))
        assertFalse(HomeNightModePolicy.isNight("gps", 23, 21, 7, false))
        assertTrue(HomeNightModePolicy.isNight("gps", 23, 21, 7, null))
        assertFalse(HomeNightModePolicy.isNight("gps", 12, 21, 7, null))
    }

    @Test
    fun autoUsesScheduleInsteadOfSolarResult() {
        assertTrue(HomeNightModePolicy.isNight("auto", 23, 21, 7, false))
        assertFalse(HomeNightModePolicy.isNight("auto", 12, 21, 7, true))
    }

    @Test
    fun wrappedScheduleTreatsLateAndEarlyHoursAsNight() {
        assertTrue(HomeNightModePolicy.isNight("auto", 23, 21, 7, null))
        assertTrue(HomeNightModePolicy.isNight("auto", 6, 21, 7, null))
        assertFalse(HomeNightModePolicy.isNight("auto", 12, 21, 7, null))
    }

    @Test
    fun daytimeScheduleIncludesStartAndExcludesEnd() {
        assertTrue(HomeNightModePolicy.isNight("auto", 7, 7, 21, null))
        assertTrue(HomeNightModePolicy.isNight("auto", 20, 7, 21, null))
        assertFalse(HomeNightModePolicy.isNight("auto", 21, 7, 21, null))
    }

    @Test
    fun equalScheduleHoursMeanNightAllDay() {
        assertTrue(HomeNightModePolicy.isNight("auto", 0, 7, 7, null))
        assertTrue(HomeNightModePolicy.isNight("auto", 12, 7, 7, null))
        assertTrue(HomeNightModePolicy.isNight("auto", 23, 7, 7, null))
    }

    @Test
    fun modeAlphaMatchesCurrentIndicatorValues() {
        assertEquals(1f, HomeNightModePolicy.modeAlpha("on"))
        assertEquals(0.4f, HomeNightModePolicy.modeAlpha("off"))
        assertEquals(0.75f, HomeNightModePolicy.modeAlpha("auto"))
        assertEquals(0.75f, HomeNightModePolicy.modeAlpha("gps"))
    }
}

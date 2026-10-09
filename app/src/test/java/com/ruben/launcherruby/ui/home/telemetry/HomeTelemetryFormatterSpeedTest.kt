package com.ruben.launcherruby.ui.home.telemetry

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTelemetryFormatterSpeedTest {

    @Test
    fun unknownSpeedRendersPlaceholder() {
        assertEquals("--", HomeTelemetryFormatter.formatSpeed(null))
        assertEquals("--", HomeTelemetryFormatter.formatSpeed(-1))
    }

    @Test
    fun stoppedSpeedRendersZero() {
        assertEquals("0", HomeTelemetryFormatter.formatSpeed(0))
    }

    @Test
    fun movingSpeedRendersValue() {
        assertEquals("72", HomeTelemetryFormatter.formatSpeed(72))
    }

    @Test
    fun mphConversionRoundsMathematically() {
        assertEquals("31", HomeTelemetryFormatter.formatSpeed(50, false))
        assertEquals("56", HomeTelemetryFormatter.formatSpeed(90, false))
        assertEquals("75", HomeTelemetryFormatter.formatSpeed(120, false))
        assertEquals("112", HomeTelemetryFormatter.formatSpeed(180, false))
    }
}

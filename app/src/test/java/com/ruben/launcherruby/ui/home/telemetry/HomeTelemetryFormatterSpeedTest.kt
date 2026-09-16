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
}

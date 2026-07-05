package com.ruben.launcherruby.hardware.canbus.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IcarTelemetryPolicyTest {

    @Test
    fun `battery-only sample updates telemetry without refreshing CAN health`() {
        val classification = classifyIcarSample(
            hasDriveData = false,
            hasCanBodyData = false,
            hasBatteryData = true
        )

        assertTrue(classification.hasAnyTelemetry)
        assertFalse(classification.refreshesCanHealth)
    }

    @Test
    fun `body data refreshes CAN health`() {
        val classification = classifyIcarSample(
            hasDriveData = false,
            hasCanBodyData = true,
            hasBatteryData = false
        )

        assertTrue(classification.hasAnyTelemetry)
        assertTrue(classification.refreshesCanHealth)
    }
}

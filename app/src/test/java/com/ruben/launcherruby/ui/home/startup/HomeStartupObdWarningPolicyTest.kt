package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import org.junit.Assert.*
import org.junit.Test

class HomeStartupObdWarningPolicyTest {
    @Test fun disabledObdDoesNotWarnAboutTorqueInstallationOrData() {
        val missing = CarState(torqueInstalled = false)
        val timeout = CarState(torqueInstalled = true, obdTimedOut = true, everReceivedObd = false)
        assertNull(HomeStartupObdWarningPolicy.resolve(false, "torque", missing))
        assertNull(HomeStartupObdWarningPolicy.resolve(false, "torque", timeout))
        assertEquals("Torque no instalado", HomeStartupObdWarningPolicy.resolve(true, "torque", missing))
        assertEquals("Torque sin datos", HomeStartupObdWarningPolicy.resolve(true, "torque", timeout))
        assertNull(HomeStartupObdWarningPolicy.resolve(true, "torque", timeout.copy(everReceivedObd = true)))
    }
    @Test fun otherSourcesDoNotRequireTorqueInstallationOrData() {
        val missing = CarState(torqueInstalled = false)
        val timeout = CarState(torqueInstalled = true, obdTimedOut = true, everReceivedObd = false)
        for (source in listOf("auto", "autoai", "icar", "native", "unknown")) {
            assertNull(source, HomeStartupObdWarningPolicy.resolve(true, source, missing))
            assertNull(source, HomeStartupObdWarningPolicy.resolve(true, source, timeout))
        }
    }
}

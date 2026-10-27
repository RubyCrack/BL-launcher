package com.ruben.launcherruby.ui.home.startup

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import org.junit.Assert.*
import org.junit.Test

class HomeStartupObdWarningPolicyTest {
    @Test fun disabledObdDoesNotWarnAboutTorqueInstallationOrData() {
        val missing = CarState(torqueInstalled = false)
        val timeout = CarState(torqueInstalled = true, obdTimedOut = true, everReceivedObd = false)
        assertNull(HomeStartupObdWarningPolicy.resolve(false, missing))
        assertNull(HomeStartupObdWarningPolicy.resolve(false, timeout))
        assertEquals("Torque no instalado", HomeStartupObdWarningPolicy.resolve(true, missing))
        assertEquals("Torque sin datos", HomeStartupObdWarningPolicy.resolve(true, timeout))
        assertNull(HomeStartupObdWarningPolicy.resolve(true, timeout.copy(everReceivedObd = true)))
    }
}

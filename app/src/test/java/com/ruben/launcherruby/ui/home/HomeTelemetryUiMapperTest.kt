package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager.CarState
import org.junit.Assert.*
import org.junit.Test

class HomeTelemetryUiMapperTest {
    @Test fun diagnosticOnlyChangesDoNotInvalidatePresentation() {
        val source = CarState(rpm = 1500, obdRpm = 1500, obdSpeed = 42, obdTimedOut = false)
        val original = HomeTelemetryUiMapper.map(source, 42)
        val next = HomeTelemetryUiMapper.map(source.copy(lastObdPidName = "VOLTAGE", everReceivedObd = true, instantConsumption = 99f), 42, original)
        assertEquals(original, next)
    }

    @Test fun displayedNumericValuesStillInvalidatePresentation() {
        val source = CarState()
        val original = HomeTelemetryUiMapper.map(source, null)
        val changed = source.copy(coolantTemp = 90, batteryVoltage = 14.2f, temperaturaExterior = 20)
        val next = HomeTelemetryUiMapper.map(changed, 0, original)
        assertNotEquals(original, next)
        assertEquals(90, next.coolantTemp)
        assertEquals(0, next.speed)
        assertEquals(20, next.ambientTemp)
    }
}

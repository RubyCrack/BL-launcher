package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ClassicSpeedometerStateTest {

    @Test
    fun missingSpeedUsesNeutralState() {
        assertEquals(ClassicSpeedometerState("--", 0, 0f), ClassicSpeedometerState.from(null))
    }

    @Test
    fun analogNeedleClampsButDigitalValueDoesNot() {
        val state = ClassicSpeedometerState.from(214)

        assertEquals("214", state.displayText)
        assertEquals(180, state.needleSpeedKmh)
        assertEquals(1f, state.needleFraction)
    }

    @Test
    fun negativeSpeedUsesNeutralState() {
        assertEquals(ClassicSpeedometerState("--", 0, 0f), ClassicSpeedometerState.from(-1))
    }
}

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
    fun analogNeedleUsesThe180KmhBoundary() {
        val atLimit = ClassicSpeedometerState.from(180)
        val aboveLimit = ClassicSpeedometerState.from(181)

        assertEquals(180, atLimit.needleSpeedKmh)
        assertEquals(1f, atLimit.needleFraction)
        assertEquals(180, aboveLimit.needleSpeedKmh)
        assertEquals(1f, aboveLimit.needleFraction)
    }

    @Test
    fun negativeSpeedUsesNeutralState() {
        assertEquals(ClassicSpeedometerState("--", 0, 0f), ClassicSpeedometerState.from(-1))
    }
    @Test fun mphChangesTheDigitalReadingWithoutChangingThePhysicalScale() {
        val km = ClassicSpeedometerState.from(50)
        val miles = ClassicSpeedometerState.from(50, inKm = false)
        assertEquals("31", miles.displayText)
        assertEquals(km.needleFraction, miles.needleFraction, 0f)
        assertEquals("--", ClassicSpeedometerState.from(null, false).displayText)
    }
}

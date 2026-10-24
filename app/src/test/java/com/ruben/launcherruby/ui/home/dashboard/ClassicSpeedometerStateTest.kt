package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicSpeedometerStateTest {

    @Test fun availabilityComesFromTheSpeedAndNeverFromFormattedText() {
        assertFalse(ClassicSpeedometerState.from(null).hasData)
        assertFalse(ClassicSpeedometerState.from(-1).hasData)
        assertTrue(ClassicSpeedometerState.from(0).hasData)
        assertTrue(ClassicSpeedometerState.from(214).hasData)
    }

    @Test fun fullDigitalValuesArePreservedInBothUnits() {
        for ((speed, mph) in listOf(0 to "0", 99 to "62", 180 to "112", 214 to "133")) {
            assertEquals(speed.toString(), ClassicSpeedometerState.from(speed).displayText)
            assertEquals(mph, ClassicSpeedometerState.from(speed, false).displayText)
        }
    }

    @Test
    fun missingSpeedUsesNeutralState() {
        val state = ClassicSpeedometerState.from(null)
        assertFalse(state.hasData)
        assertEquals("--", state.displayText)
        assertEquals(0f, state.needleFraction, 0f)
    }

    @Test
    fun analogNeedleClampsButDigitalValueDoesNot() {
        val state = ClassicSpeedometerState.from(214)

        assertEquals("214", state.displayText)
        assertEquals(1f, state.needleFraction)
    }

    @Test
    fun analogNeedleUsesThe180KmhBoundary() {
        val atLimit = ClassicSpeedometerState.from(180)
        val aboveLimit = ClassicSpeedometerState.from(181)

        assertEquals(1f, atLimit.needleFraction)
        assertEquals(1f, aboveLimit.needleFraction)
    }

    @Test
    fun negativeSpeedUsesNeutralState() {
        val state = ClassicSpeedometerState.from(-1)
        assertFalse(state.hasData)
        assertEquals("--", state.displayText)
        assertEquals(0f, state.needleFraction, 0f)
    }
    @Test fun mphChangesTheDigitalReadingWithoutChangingThePhysicalScale() {
        val km = ClassicSpeedometerState.from(50)
        val miles = ClassicSpeedometerState.from(50, inKm = false)
        assertEquals("31", miles.displayText)
        assertEquals(km.needleFraction, miles.needleFraction, 0f)
        assertEquals("--", ClassicSpeedometerState.from(null, false).displayText)
    }
}

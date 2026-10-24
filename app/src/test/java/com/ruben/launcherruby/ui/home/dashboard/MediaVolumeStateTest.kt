package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaVolumeStateTest {

    @Test
    fun normalizesInvalidAndOutOfRangeValues() {
        val invalid = MediaVolumeState.normalize(-2, 0)
        assertEquals(0, invalid.current)
        assertEquals(1, invalid.maximum)
        val aboveMaximum = MediaVolumeState.normalize(99, 15)
        assertEquals(15, aboveMaximum.current)
        assertEquals(15, aboveMaximum.maximum)
    }

    @Test
    fun preservesThePlatformScaleAndItsEndpoints() {
        for (current in listOf(0, 7, 15)) {
            val state = MediaVolumeState.normalize(current, 15)
            assertEquals(current, state.current)
            assertEquals(15, state.maximum)
        }
        assertEquals(Int.MAX_VALUE, MediaVolumeState.normalize(Int.MAX_VALUE, Int.MAX_VALUE).current)
    }
}

package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaVolumeStateTest {

    @Test
    fun normalizesInvalidAndOutOfRangeValues() {
        assertEquals(MediaVolumeState(0, 1, 0), MediaVolumeState.normalize(-2, 0))
        assertEquals(MediaVolumeState(15, 15, 100), MediaVolumeState.normalize(99, 15))
    }

    @Test
    fun percentageRoundsWithinZeroToOneHundred() {
        assertEquals(47, MediaVolumeState.normalize(7, 15).percent)
    }
}

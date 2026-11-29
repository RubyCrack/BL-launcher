package com.ruben.launcherruby.features.maps

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FreeformTapExclusionTest {
    @Test
    fun excludesOnlyTheAreaOutsideTheMap() {
        assertEquals(
            listOf(Rect(0, 0, 1280, 20), Rect(0, 650, 1280, 720),
                Rect(0, 20, 10, 650), Rect(800, 20, 1280, 650)),
            FreeformTapExclusion.outsideMapRegions(1280, 720, Rect(10, 20, 800, 650))
        )
    }

    @Test
    fun invalidOrOffscreenMapClearsEveryRegion() {
        assertEquals(
            List(4) { Rect() },
            FreeformTapExclusion.outsideMapRegions(1280, 720, Rect(1400, 20, 1500, 650))
        )
    }
}

package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicCompassTapeResolverTest {

    @Test
    fun deltaDegreesHandlesWrapAroundCorrectly() {
        assertEquals(0f, ClassicCompassTapeResolver.deltaDegrees(0f, 0f), 0.01f)
        assertEquals(-10f, ClassicCompassTapeResolver.deltaDegrees(350f, 0f), 0.01f)
        assertEquals(10f, ClassicCompassTapeResolver.deltaDegrees(10f, 0f), 0.01f)
        assertEquals(10f, ClassicCompassTapeResolver.deltaDegrees(0f, 350f), 0.01f)
        assertEquals(-10f, ClassicCompassTapeResolver.deltaDegrees(0f, 10f), 0.01f)
    }


}

package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicCanvasStatusPolicyTest {
    @Test
    fun disabledCanvasNeverReportsAFalsePause() {
        assertEquals(null, MusicCanvasStatusPolicy.pausedReason(false, false, false))
        assertEquals(null, MusicCanvasStatusPolicy.pausedReason(false, true, true))
    }

    @Test
    fun storedCanvasExplainsTheFirstBlockingDependency() {
        assertEquals(
            MusicCanvasPausedReason.BACKGROUND,
            MusicCanvasStatusPolicy.pausedReason(true, false, false)
        )
        assertEquals(
            MusicCanvasPausedReason.MOTION,
            MusicCanvasStatusPolicy.pausedReason(true, true, false)
        )
        assertEquals(null, MusicCanvasStatusPolicy.pausedReason(true, true, true))
    }
}

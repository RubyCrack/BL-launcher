package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicProgressAccessibilityContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicProgressController.kt"
    ).readText()

    @Test
    fun seekOverlayExposesRangeAndAccessibilityActions() {
        assertTrue(source.contains("AccessibilityNodeInfoCompat.RangeInfoCompat.obtain("))
        assertTrue(source.contains("ACTION_SCROLL_FORWARD"))
        assertTrue(source.contains("ACTION_SCROLL_BACKWARD"))
        assertTrue(source.contains("musicManager.seekTo(targetMs, state)"))
    }

    @Test
    fun ringProgressRemainsASeekTargetWithoutCoveringControls() {
        assertTrue(source.contains("configureSeekTarget(views.musicProgressRing)"))
        assertTrue(source.contains("isTrackHit(event.x, event.y)"))
    }
}

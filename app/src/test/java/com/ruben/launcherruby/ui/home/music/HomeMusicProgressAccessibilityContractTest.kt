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
        assertTrue(source.contains("views.musicProgressRing?.isClickable = soportado"))

        val pillSource = File(
            "src/main/java/com/ruben/launcherruby/ui/views/PillProgressView.kt"
        ).readText()
        assertTrue(pillSource.contains("override fun onTouchEvent(event: MotionEvent)"))
        assertTrue(pillSource.contains("if (!isTrackHit(event.x, event.y))"))

        val classicXml = File(
            "src/main/res/layout/activity_home.xml"
        ).readText()
        val ringIndex = classicXml.indexOf("android:id=\"@+id/musicProgressRing\"")
        val btnPrevIndex = classicXml.indexOf("android:id=\"@+id/btnPrev\"")
        assertTrue("Ring must be placed before buttons so buttons keep higher Z-order touch precedence", ringIndex in 0 until btnPrevIndex)
    }
}

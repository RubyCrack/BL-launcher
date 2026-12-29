package com.ruben.launcherruby.features.maps

import android.content.ComponentName
import android.graphics.Rect
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class FreeformCaptionCollapseServiceTest {

    @Test
    fun computeLeftEdgeSwipeDragsOffsetWazeBackToTargetLeftIgnoringSurfaceInsets() {
        val target = Rect(6, 24, 828, 626)
        // Android 9 reports freeform AccessibilityWindowInfo shifted by surfaceInsets (-40 px)
        val waze = Rect(-18, -16, 788, 586)
        val swipe = FreeformCaptionCollapseService.computeLeftEdgeSwipe(target, waze)
        assertNotNull(swipe)
        assertEquals(16f, swipe!!.startX, 0.01f)
        assertEquals(6f, swipe.endX, 0.01f)
        assertEquals(325f, swipe.y, 0.01f)
    }

    @Test
    fun computeLeftEdgeSwipeSkipsWhenWazeMatchesTargetWidthOrIsResizedFarAway() {
        val target = Rect(6, 24, 828, 626)
        assertNull(FreeformCaptionCollapseService.computeLeftEdgeSwipe(target, Rect(-34, -16, 788, 586)))
        assertNull(FreeformCaptionCollapseService.computeLeftEdgeSwipe(target, Rect(-31, -16, 788, 586)))
        assertNull(FreeformCaptionCollapseService.computeLeftEdgeSwipe(target, Rect(120, 24, 828, 626)))
    }

    @Test
    fun isEnabledInSettingsMatchesExactComponentName() {
        val app = RuntimeEnvironment.getApplication()
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, null)
        assertFalse(FreeformCaptionCollapseService.isEnabledInSettings(app))

        val component = ComponentName(app, FreeformCaptionCollapseService::class.java).flattenToString()
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "other/svc:$component")
        assertTrue(FreeformCaptionCollapseService.isEnabledInSettings(app))
    }
}

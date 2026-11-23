package com.ruben.launcherruby.ui.home

import android.app.Application
import android.view.View
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import com.ruben.launcherruby.ui.views.PillProgressView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeViewsTest {

    @Test
    fun clearMusicViewsClearsTouchListenersAndAccessibilityDelegatesOnSeekTargets() {
        val context = RuntimeEnvironment.getApplication()
        val touchTarget = View(context)
        val ring = PillProgressView(context)
        var touchCalls = 0

        ViewCompat.setAccessibilityDelegate(touchTarget, object : AccessibilityDelegateCompat() {})
        ViewCompat.setAccessibilityDelegate(ring, object : AccessibilityDelegateCompat() {})
        touchTarget.setOnTouchListener { _, _ -> touchCalls++; true }
        ring.setOnTouchListener { _, _ -> touchCalls++; true }

        assertTrue(ViewCompat.hasAccessibilityDelegate(touchTarget))
        assertTrue(ViewCompat.hasAccessibilityDelegate(ring))

        val views = HomeViews().apply {
            musicProgressTouch = touchTarget
            musicProgressRing = ring
        }

        views.clearMusicViews()

        assertNull(views.musicProgressTouch)
        assertNull(views.musicProgressRing)
        assertFalse(ViewCompat.hasAccessibilityDelegate(touchTarget))
        assertFalse(ViewCompat.hasAccessibilityDelegate(ring))

        val down = android.view.MotionEvent.obtain(0L, 0L, android.view.MotionEvent.ACTION_DOWN, 10f, 2f, 0)
        try {
            touchTarget.dispatchTouchEvent(down)
            ring.dispatchTouchEvent(down)
        } finally {
            down.recycle()
        }
        assertTrue(touchCalls == 0)
    }
}

package com.ruben.launcherruby.ui.views

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.testing.MotionTestActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SafeRouteClickTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MotionTestActivity
    private lateinit var view: SafeRouteView

    @Before fun openHost() {
        activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext,
            MotionTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MotionTestActivity
        instrumentation.runOnMainSync {
            view = SafeRouteView(activity)
            val density = activity.resources.displayMetrics.density
            activity.setContentView(view, ViewGroup.LayoutParams((320 * density).toInt(), (100 * density).toInt()))
            view.badgeScopedLogToggle = true
        }
        instrumentation.waitForIdleSync()
    }

    @After fun closeHost() = instrumentation.runOnMainSync { activity.finish() }

    @Test fun accessibilityAndBadgeTouchEachInvokeRecordingExactlyOnce() {
        instrumentation.runOnMainSync {
            var clicks = 0
            view.onLogBadgeClick = { clicks++ }
            assertTrue(view.performClick())
            assertEquals(1, clicks)
            val badge = badgeBounds()
            assertTrue(touch(MotionEvent.ACTION_DOWN, badge.centerX, badge.centerY))
            assertTrue(touch(MotionEvent.ACTION_UP, badge.centerX, badge.centerY))
            assertEquals(2, clicks)
        }
    }

    @Test fun cancelledAndOffBadgeGesturesDoNotInvokeRecording() {
        instrumentation.runOnMainSync {
            var clicks = 0
            view.onLogBadgeClick = { clicks++ }
            val badge = badgeBounds()
            assertTrue(touch(MotionEvent.ACTION_DOWN, badge.centerX, badge.centerY))
            touch(MotionEvent.ACTION_CANCEL, badge.centerX, badge.centerY)
            touch(MotionEvent.ACTION_UP, badge.centerX, badge.centerY)
            assertTrue(touch(MotionEvent.ACTION_DOWN, badge.centerX, badge.centerY))
            assertFalse(touch(MotionEvent.ACTION_UP, 0f, 0f))
            assertFalse(touch(MotionEvent.ACTION_DOWN, 0f, 0f))
            assertFalse(touch(MotionEvent.ACTION_UP, 0f, 0f))
            assertEquals(0, clicks)
        }
    }

    @Test fun unscopedClickAndTouchKeepTheNormalViewListener() {
        var clicks = 0
        var recordingClicks = 0
        instrumentation.runOnMainSync {
            view.badgeScopedLogToggle = false
            view.onLogBadgeClick = { recordingClicks++ }
            view.setOnClickListener { clicks++ }
            assertTrue(view.performClick())
            assertEquals(1, clicks)
            val x = view.width * 0.2f
            val y = view.height * 0.5f
            assertTrue(touch(MotionEvent.ACTION_DOWN, x, y))
            assertTrue(touch(MotionEvent.ACTION_UP, x, y))
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            assertEquals(2, clicks)
            assertEquals(0, recordingClicks)
        }
    }

    private fun badgeBounds(): SafeRouteBadgeBounds = SafeRouteBadgeBounds.resolve(
        view.width.toFloat(), view.height.toFloat(), activity.resources.displayMetrics.density, compact = true
    )

    private fun touch(action: Int, x: Float, y: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        return try {
            view.dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }
}

package com.ruben.launcherruby.ui.views

import android.app.Activity
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper
import android.animation.ValueAnimator
import java.time.Duration

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class CircularGaugeViewRuntimeTest {
    private fun field(view: CircularGaugeView, name: String): Any =
        CircularGaugeView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(view)!!

    @Test fun preservesFractionalSamplesAndRecoveryFromUnknown() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val view = CircularGaugeView(host.get())
            view.configure(0f, 2f, "TURBO", "BAR", Color.CYAN)
            for (value in listOf(0f, 0.1f, 0.3f, 0.4f, Float.NaN, 0.2f)) {
                view.updateValue(value)
                assertEquals(if (value.isNaN()) 0f else value, field(view, "targetValue") as Float, 0f)
            }
            view.configure(10f, 15f, "VOLTAGE", "V", Color.CYAN)
            view.updateValue(12f)
            view.updateValue(12.2f)
            assertEquals(12.2f, field(view, "targetValue") as Float, 0f)
        } finally { host.pause().stop().destroy() }
    }

    @Test fun displaysActualReadingsOutsideTheDialScale() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val bitmap = android.graphics.Bitmap.createBitmap(240, 240, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            val view = CircularGaugeView(host.get())
            view.layout(0, 0, 240, 240)
            val canvas = android.graphics.Canvas(bitmap)
            for ((minimum, maximum, reading) in listOf(
                Triple(40f, 120f, 12f), Triple(40f, 120f, -5f),
                Triple(10f, 15f, 15.8f), Triple(10f, 15f, 9.2f),
                Triple(0f, 2f, 2.4f)
            )) {
                view.configure(minimum, maximum, "SENSOR", "", Color.CYAN)
                view.updateValue(reading)
                repeat(400) { view.draw(canvas) }
                val buffer = field(view, "valueBuffer") as CharArray
                val start = field(view, "valueBufferStart") as Int
                val count = field(view, "valueCharCount") as Int
                assertEquals(java.lang.String.format(java.util.Locale.US, "%.1f", reading), String(buffer, start, count))
            }
            view.updateValue(Float.NaN)
            view.draw(canvas)
            assertTrue(field(view, "isUnknown") as Boolean)
            view.updateValue(1.2f)
            repeat(400) { view.draw(canvas) }
            assertFalse(field(view, "isUnknown") as Boolean)
            assertEquals(1.2f, field(view, "needleValue") as Float, 0.0001f)
        } finally { bitmap.recycle(); host.pause().stop().destroy() }
    }

    @Test fun reattachmentPreservesConfiguredDialPixelsAndReading() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val before = android.graphics.Bitmap.createBitmap(240, 240, android.graphics.Bitmap.Config.ARGB_8888)
        val after = android.graphics.Bitmap.createBitmap(240, 240, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            val parent = FrameLayout(host.get())
            val view = CircularGaugeView(host.get())
            view.setMotionActive(false)
            view.configure(10f, 15f, "VOLTAGE", "V", Color.CYAN)
            parent.addView(view, FrameLayout.LayoutParams(240, 240))
            host.get().setContentView(parent)
            view.layout(0, 0, 240, 240)
            view.updateValue(12.2f)
            view.draw(android.graphics.Canvas(before))
            parent.removeView(view)
            parent.addView(view, FrameLayout.LayoutParams(240, 240))
            view.layout(0, 0, 240, 240)
            view.draw(android.graphics.Canvas(after))
            assertTrue("Dial changed after reattachment", before.sameAs(after))
            assertEquals(12.2f, field(view, "needleValue") as Float, 0f)
        } finally { before.recycle(); after.recycle(); host.pause().stop().destroy() }
    }

    @Test fun hidingParentCancelsPendingAndRunningCalibration() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val parent = FrameLayout(host.get())
            val view = CircularGaugeView(host.get())
            view.configure(0f, 2f, "TURBO", "BAR", Color.CYAN)
            parent.addView(view)
            host.get().setContentView(parent)
            host.visible()
            parent.visibility = View.GONE
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(700))
            val animator = field(view, "calibrationAnimator") as ValueAnimator
            assertFalse(animator.isStarted)
            assertTrue(view.isAttachedToWindow)
            parent.visibility = View.VISIBLE
            assertTrue("shown=${view.isShown}, window=${view.windowVisibility}", view.isShown && view.windowVisibility == View.VISIBLE)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(650))
            assertTrue(field(view, "calibrationStarted") as Boolean)
            parent.visibility = View.GONE
            assertFalse(animator.isStarted)
            view.updateValue(0.3f)
            parent.visibility = View.VISIBLE
            view.setMotionActive(false)
            assertFalse(field(view, "motionVisible") as Boolean)
            assertFalse(animator.isStarted)
            view.updateValue(0.4f)
            view.setMotionActive(true)
            assertEquals(0.4f, field(view, "needleValue") as Float, 0f)
        } finally { host.pause().stop().destroy() }
    }
}

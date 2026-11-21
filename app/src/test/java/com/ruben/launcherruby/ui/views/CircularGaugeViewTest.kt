package com.ruben.launcherruby.ui.views

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class CircularGaugeViewTest {

    @Test
    fun firstReadingOfMinusZeroPointOneRendersIntoValueBuffer() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        try {
            val view = CircularGaugeView(host.get())
            view.setMotionActive(false)
            view.configure(-10f, 10f, "TEMP", "C", Color.CYAN)
            view.layout(0, 0, 240, 240)
            view.updateValue(-0.1f)
            view.draw(Canvas(bitmap))
            assertEquals("-0.1", renderedBufferText(view))
        } finally {
            bitmap.recycle()
            host.pause().stop().destroy()
        }
    }

    @Test
    fun nonFiniteReadingsEnterUnknownStateAndRecoverCleanly() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        try {
            val view = CircularGaugeView(host.get())
            view.setMotionActive(false)
            view.configure(10f, 15f, "VOLT", "V", Color.CYAN)
            view.layout(0, 0, 240, 240)
            val canvas = Canvas(bitmap)

            for (nonFinite in listOf(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN)) {
                view.updateValue(12.5f)
                view.draw(canvas)
                assertFalse(field(view, "isUnknown") as Boolean)
                assertEquals("12.5", renderedBufferText(view))

                view.updateValue(nonFinite)
                view.draw(canvas)
                assertTrue("Expected unknown state for $nonFinite", field(view, "isUnknown") as Boolean)
                assertEquals(10f, field(view, "needleValue") as Float, 0f)
                assertEquals("12.5", renderedBufferText(view))
            }

            view.updateValue(12.5f)
            view.draw(canvas)
            assertFalse(field(view, "isUnknown") as Boolean)
            assertEquals("12.5", renderedBufferText(view))
        } finally {
            bitmap.recycle()
            host.pause().stop().destroy()
        }
    }

    @Test
    fun roundingFormatsFourteenPointOneNineNineAsFourteenPointTwoAndClampsExtremes() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        try {
            val view = CircularGaugeView(host.get())
            view.setMotionActive(false)
            view.configure(0f, 20f, "VOLT", "V", Color.CYAN)
            view.layout(0, 0, 240, 240)
            val canvas = Canvas(bitmap)

            view.updateValue(14.199f)
            view.draw(canvas)
            assertEquals("14.2", renderedBufferText(view))

            view.updateValue(1e12f)
            view.draw(canvas)
            assertEquals("999999.9", renderedBufferText(view))

            view.updateValue(-1e12f)
            view.draw(canvas)
            assertEquals("-99999.9", renderedBufferText(view))
        } finally {
            bitmap.recycle()
            host.pause().stop().destroy()
        }
    }

    @Test
    fun configureRequestsRedrawEvenWhenValueEqualsTargetValue() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val view = CircularGaugeView(host.get())
            val parent = FrameLayout(host.get()).apply { addView(view, 240, 240) }
            host.get().setContentView(parent)
            host.visible()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))

            val shadowView = shadowOf(view)
            shadowView.clearWasInvalidated()
            assertEquals(0f, field(view, "targetValue") as Float, 0f)

            view.configure(10f, 15f, "VOLTAGE", "V", Color.GREEN)
            assertTrue(shadowView.wasInvalidated())
        } finally {
            host.pause().stop().destroy()
        }
    }

    @Test
    fun syncMotionVisibilityCancelsPendingFrameCallbackUnderReducedMotion() {
        val setDurationScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        setDurationScale.invoke(null, 0f)
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val view = CircularGaugeView(host.get()).apply {
                configure(0f, 100f, "TEMP", "C", Color.CYAN)
            }
            val parent = FrameLayout(host.get()).apply { addView(view, 240, 240) }
            host.get().setContentView(parent)
            host.visible()

            val scheduler = field(view, "frameScheduler") as ViewFrameScheduler
            val shadowView = shadowOf(view)
            val looper = shadowOf(Looper.getMainLooper())

            // First reading runs immediately and arms the frame gate; second within 33ms schedules pending callback.
            view.updateValue(20f)
            looper.idleFor(Duration.ofMillis(5))
            shadowView.clearWasInvalidated()
            view.updateValue(40f)
            assertNotEqualsLong(Long.MIN_VALUE, field(scheduler, "pendingDeadline") as Long)

            // Disabling motion (ACC_OFF) under REDUCED_MOTION must cancel the pending callback immediately.
            view.setMotionActive(false)
            assertEquals(Long.MIN_VALUE, field(scheduler, "pendingDeadline") as Long)
            looper.idleFor(Duration.ofMillis(100))
            assertFalse(shadowView.wasInvalidated())
        } finally {
            host.pause().stop().destroy()
            setDurationScale.invoke(null, 1f)
        }
    }

    @Test
    fun visibleInstrumentsRepaintTheirSnappedStateWhenEnteringHot() {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val activity = owner.get()
            val gauge = CircularGaugeView(activity)
            val tacho = AngularTachoView(activity)
            val classic = ClassicSpeedometerView(activity)
            val instruments = listOf(gauge, tacho, classic)
            activity.setContentView(FrameLayout(activity).apply {
                instruments.forEach { addView(it, 240, 240) }
            })
            instruments.forEach { assertTrue(it.isAttachedToWindow && it.isShown) }
            gauge.configure(0f, 100f, "LOAD", "%", Color.CYAN)
            gauge.updateValue(70f)
            tacho.setRpm(2_500)
            instruments.forEach { shadowOf(it as View).clearWasInvalidated() }

            gauge.setThermalLevel(ThermalLevel.HOT)
            tacho.setThermalLevel(ThermalLevel.HOT)
            classic.setThermalLevel(ThermalLevel.HOT)

            assertEquals(70f, field(gauge, "needleValue") as Float, 0f)
            assertEquals(2_500f, field(tacho, "rpmDisplay") as Float, 0f)
            instruments.forEach { assertTrue(it.javaClass.simpleName, shadowOf(it as View).wasInvalidated()) }
        } finally {
            owner.pause().stop().destroy()
        }
    }

    private fun renderedBufferText(view: CircularGaugeView): String {
        val buffer = field(view, "valueBuffer") as CharArray
        val start = field(view, "valueBufferStart") as Int
        val count = field(view, "valueCharCount") as Int
        return String(buffer, start, count)
    }

    private fun assertNotEqualsLong(unexpected: Long, actual: Long) {
        assertTrue("Expected value != $unexpected", unexpected != actual)
    }

    private fun field(owner: Any, name: String): Any =
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)!!
}

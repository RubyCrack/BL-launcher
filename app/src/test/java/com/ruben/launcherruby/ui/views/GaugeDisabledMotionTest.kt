package com.ruben.launcherruby.ui.views

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.widget.FrameLayout
import com.ruben.launcherruby.ui.home.telemetry.HomeNeedleSweepController
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GaugeDisabledMotionTest {
    @Test fun disabledSystemAnimationsSnapGaugesAndSuppressCalibrationAndSweep() {
        val scale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        scale.invoke(null, 0f)
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        try {
            val parent = FrameLayout(host.get())
            val circular = CircularGaugeView(host.get()).apply { configure(0f, 100f, "SENSOR", "", Color.CYAN) }
            val tacho = AngularTachoView(host.get())
            val classic = ClassicSpeedometerView(host.get())
            listOf(circular, tacho, classic).forEach { parent.addView(it, FrameLayout.LayoutParams(240, 240)) }
            host.get().setContentView(parent)
            host.visible()
            circular.updateValue(72f)
            tacho.setRpm(3200)
            classic.setSpeed(80)
            classic.setBearing(355f)
            classic.setBearing(5f)
            val canvas = Canvas(bitmap)
            listOf(circular, tacho, classic).forEach {
                it.layout(0, 0, 240, 240)
                it.draw(canvas)
                assertFalse(it.javaClass.getDeclaredMethod("canAnimate").apply { isAccessible = true }.invoke(it) as Boolean)
            }
            assertEquals(72f, field(circular, "needleValue") as Float, 0f)
            assertEquals(3200f, field(tacho, "rpmDisplay") as Float, 0f)
            assertEquals(com.ruben.launcherruby.ui.home.dashboard.ClassicSpeedometerState.from(80, true).needleFraction,
                field(classic, "renderedNeedleFraction") as Float, 0f)
            assertEquals(5f, field(classic, "renderedBearing") as Float, 0f)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            assertFalse((field(circular, "calibrationAnimator") as ValueAnimator).isStarted)
            assertFalse((field(tacho, "calibrationAnimator") as ValueAnimator).isStarted)
            val sweep = HomeNeedleSweepController({ _, _ -> fail("Disabled sweep wrote a frame") }, { null }, { false }, {})
            assertFalse(sweep.start())
        } finally {
            host.pause().stop().destroy()
            bitmap.recycle()
            scale.invoke(null, 1f)
        }
    }

    @Test fun headingAcrossNorthUsesTheShortArc() {
        val resolver = com.ruben.launcherruby.ui.home.dashboard.ClassicCompassTapeResolver
        assertEquals(10f, resolver.deltaDegrees(5f, 355f), 0f)
        assertEquals(357.5f, resolver.interpolate(355f, 5f, 0.25f), 0f)
    }

    @Test fun resumingWithSystemAnimationsDisabledRequestsOneDrawForBothInstruments() {
        val scale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        scale.invoke(null, 0f)
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val circular = CircularGaugeView(host.get()).apply { configure(0f, 100f, "SENSOR", "", Color.CYAN) }
            val tacho = AngularTachoView(host.get())
            val parent = FrameLayout(host.get()).apply {
                addView(circular, 240, 240)
                addView(tacho, 240, 240)
            }
            host.get().setContentView(parent)
            host.visible()
            val looper = shadowOf(Looper.getMainLooper())
            looper.idleFor(Duration.ofMillis(100))

            circular.setMotionActive(false)
            tacho.setMotionActive(false)
            val gaugeShadow = shadowOf(circular)
            val tachoShadow = shadowOf(tacho)
            gaugeShadow.clearWasInvalidated()
            tachoShadow.clearWasInvalidated()
            circular.updateValue(72f)
            tacho.setRpm(3200)
            assertFalse(gaugeShadow.wasInvalidated())
            assertFalse(tachoShadow.wasInvalidated())

            circular.setMotionActive(true)
            tacho.setMotionActive(true)
            assertTrue(gaugeShadow.wasInvalidated())
            assertTrue(tachoShadow.wasInvalidated())
            gaugeShadow.clearWasInvalidated()
            tachoShadow.clearWasInvalidated()
            looper.idleFor(Duration.ofSeconds(3))
            assertFalse(gaugeShadow.wasInvalidated())
            assertFalse(tachoShadow.wasInvalidated())
        } finally {
            host.pause().stop().destroy()
            scale.invoke(null, 1f)
        }
    }

    @Test fun tinyTachoBoundsSweepIsolationAndMidHoldAnimationDisable() {
        val scale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        scale.invoke(null, 1f)
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        try {
            val tacho = AngularTachoView(host.get())
            host.get().setContentView(FrameLayout(host.get()).apply { addView(tacho, 10, 80) })
            host.visible()
            val canvas = Canvas(bitmap)
            // Point 4: tiny 10x80 width must not throw IllegalArgumentException in coerceIn
            tacho.layout(0, 0, 10, 80)
            tacho.draw(canvas)

            tacho.layout(0, 0, 240, 240)
            // Point 1: sweep does not contaminate rpmPeak
            tacho.renderSweep(8000)
            assertEquals(0f, field(tacho, "rpmPeak") as Float, 0f)
            tacho.renderSweep(0)
            assertEquals(0f, field(tacho, "rpmPeak") as Float, 0f)

            // Point 2: disabling animations mid-hold snaps both display and frozen peak on draw
            tacho.setRpm(4200)
            tacho.draw(canvas)
            tacho.setRpm(800)
            assertEquals(4200f, field(tacho, "rpmPeak") as Float, 0f)
            scale.invoke(null, 0f)
            tacho.draw(canvas)
            assertEquals(800f, field(tacho, "rpmDisplay") as Float, 0f)
            assertEquals(800f, field(tacho, "rpmPeak") as Float, 0f)
        } finally {
            host.pause().stop().destroy()
            bitmap.recycle()
            scale.invoke(null, 1f)
        }
    }

    private fun field(owner: Any, name: String): Any? = owner.javaClass.getDeclaredField(name).run {
        isAccessible = true; get(owner)
    }
}

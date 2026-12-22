package com.ruben.launcherruby.ui.views

import android.animation.ValueAnimator
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import java.util.function.Consumer
import java.util.function.LongSupplier
import java.util.function.ObjLongConsumer
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.widget.FrameLayout
import com.ruben.launcherruby.core.thermal.ThermalLevel
import android.app.Activity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import android.os.Looper
import java.time.Duration

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class PerformanceThermalBudgetTest {
    @Test fun warmLimitsBothInstrumentsAndNormalRestoresTheirBudget() = withInstruments { tacho, gauge ->
        for (view in listOf(tacho, gauge)) {
            thermal(view, ThermalLevel.WARM)
            assertEquals(50L, interval(view))
            thermal(view, ThermalLevel.NORMAL)
            assertEquals(33L, interval(view))
        }
    }

    @Test fun warmAndHotSkipOnlyTheMetalHaloAndRestoreTheUsersChoiceWhenCool() = withInstruments { _, gauge ->
        val bitmap = Bitmap.createBitmap(300, 250, Bitmap.Config.ARGB_8888)
        var pathDraws = 0
        val canvas = object : Canvas(bitmap) {
            override fun drawPath(path: Path, paint: Paint) {
                pathDraws++
                super.drawPath(path, paint)
            }
        }
        fun pathsDrawn(): Int {
            pathDraws = 0
            gauge.draw(canvas)
            return pathDraws
        }
        try {
            assertEquals(4, pathsDrawn())
            for (level in listOf(ThermalLevel.WARM, ThermalLevel.HOT)) {
                gauge.setThermalLevel(level)
                assertTrue(gauge.isMetalGlowEnabled)
                assertEquals(2, pathsDrawn())
            }
            gauge.setThermalLevel(ThermalLevel.NORMAL)
            assertEquals(4, pathsDrawn())
            gauge.setThermalLevel(ThermalLevel.WARM)
            gauge.isMetalGlowEnabled = false
            gauge.setThermalLevel(ThermalLevel.NORMAL)
            assertEquals(2, pathsDrawn())
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun resumingWhileHotRequestsTheReadingAccumulatedDuringPause() = withInstruments { tacho, gauge ->
        for (view in listOf(tacho, gauge)) {
            thermal(view, ThermalLevel.HOT)
            var frames = 0
            val scheduler = ViewFrameScheduler(null, {
                view.javaClass.getDeclaredMethod("canRender").apply { isAccessible = true }.invoke(view) as Boolean
            }, LongSupplier { 1000L }, Runnable { frames++ }, ObjLongConsumer { _, _ -> }, Consumer { })
            view.javaClass.getDeclaredField("frameScheduler").apply { isAccessible = true }.set(view, scheduler)
            view.javaClass.getMethod("setMotionActive", Boolean::class.javaPrimitiveType).invoke(view, false)
            if (view is AngularTachoView) view.setRpm(3500) else gauge.updateValue(60f)
            assertEquals(0, frames)
            view.javaClass.getMethod("setMotionActive", Boolean::class.javaPrimitiveType).invoke(view, true)
            assertEquals("HOT must repaint on resume even though animation stays disabled", 1, frames)
        }
    }

    @Test fun hotCancelsCalibrationAndKeepsNewReadingsWithoutInterpolation() = withInstruments { tacho, gauge ->
        tacho.setRpm(2000)
        gauge.updateValue(20f)
        for (view in listOf(tacho, gauge)) {
            thermal(view, ThermalLevel.HOT)
            assertNull(interval(view))
            assertFalse((field(view, "calibrationAnimator") as ValueAnimator).isRunning)
        }
        tacho.setRpm(4200)
        gauge.updateValue(80f)
        val bitmap = Bitmap.createBitmap(300, 250, Bitmap.Config.ARGB_8888)
        try {
            tacho.draw(Canvas(bitmap)); gauge.draw(Canvas(bitmap))
            assertEquals(4200f, field(tacho, "rpmDisplay") as Float, 0f)
            assertEquals(80f, field(gauge, "needleValue") as Float, 0f)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            for (view in listOf(tacho, gauge)) assertFalse((field(view, "calibrationAnimator") as ValueAnimator).isRunning)
            assertFalse(field(tacho, "demoActive") as Boolean)
            for (view in listOf(tacho, gauge)) thermal(view, ThermalLevel.NORMAL)
            tacho.setRpm(4800); gauge.updateValue(95f)
            tacho.draw(Canvas(bitmap)); gauge.draw(Canvas(bitmap))
            assertTrue((field(tacho, "rpmDisplay") as Float) < 4800f)
            assertTrue((field(gauge, "needleValue") as Float) < 95f)
        } finally { bitmap.recycle() }
    }

    @Test fun idleZeroRpmRunsEntranceCalibrationWithoutInfiniteDemoLoop() = withInstruments { tacho, _ ->
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
        assertFalse(field(tacho, "demoActive") as Boolean)
        assertNull(field(tacho, "demoAnimator"))
    }

    private fun thermal(view: View, level: ThermalLevel) =
        view.javaClass.getMethod("setThermalLevel", ThermalLevel::class.java).invoke(view, level)
    private fun interval(view: View): Any? = field(field(view, "frameScheduler")!!, "intervalMs")
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)

    private fun withInstruments(test: (AngularTachoView, CircularGaugeView) -> Unit) {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val activity = owner.get()
        val tacho = AngularTachoView(activity)
        val gauge = CircularGaugeView(activity).apply { configure(0f, 100f, "LOAD", "%", android.graphics.Color.CYAN) }
        val parent = FrameLayout(activity).apply { addView(tacho, 300, 250); addView(gauge, 300, 250) }
        activity.setContentView(parent)
        owner.visible()
        parent.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY))
        parent.layout(0, 0, 600, 300)
        try { test(tacho, gauge) } finally { owner.pause().stop().destroy() }
    }
}

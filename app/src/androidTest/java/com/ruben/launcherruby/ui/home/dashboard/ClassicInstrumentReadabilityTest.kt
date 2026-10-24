package com.ruben.launcherruby.ui.home.dashboard

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import com.ruben.launcherruby.ui.views.ClassicSpeedometerView
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClassicInstrumentReadabilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun registeredPalettesRetainContrastThroughTheActualGlassStyle() = instrumentation.runOnMainSync {
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_LauncherRuby)
        val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        val controller = HomeClassicDashboardController(context, owner.lifecycleScope, binding, HomeViews()) {}
        try {
            assertEquals(9, ThemeManager.themeNames.size)
            for (theme in ThemeManager.themeNames) for (quality in listOf("standard", "enhanced")) {
                val colors = ThemeManager.getThemeColors(theme)
                controller.applyThemeColors(colors.primary, colors.secondary, colors.accent)
                HomeGraphicsQualityStyler.apply(binding.root, "classic", quality, colors.accent, allowEntryFeedback = false)
                val background = binding.classicSpeedThemeBackground.background as GradientDrawable
                val glass = binding.classicSpeedGlassOverlay.background as GradientDrawable
                for (surface in background.colors!!) for (overlay in glass.colors!!) {
                    val effective = if (binding.classicSpeedGlassOverlay.visibility == View.VISIBLE)
                        ColorUtils.compositeColors(overlay, surface) else surface
                    for (name in listOf("compassNorthPaint", "compassTextPaint", "valueTextPaint", "unitTextPaint", "scaleTextPaint")) {
                        val paint = field(binding.classicSpeedometer, name) as Paint
                        assertTrue("$theme/$quality/$name", ColorUtils.calculateContrast(paint.color, effective) >= 4.5)
                    }
                }
            }
        } finally { controller.destroy(); owner.lifecycleScope.cancel() }
    }

    @Test fun fullReadingsFitRealCanvasAtCompactSizesAndEnlargedFonts() = instrumentation.runOnMainSync {
        for ((width, height) in listOf(800 to 480, 1024 to 600)) for (font in listOf(1f, 1.3f)) {
            val base = instrumentation.targetContext
            val context = ContextThemeWrapper(base.createConfigurationContext(Configuration(base.resources.configuration).apply {
                densityDpi = 160
                fontScale = font
                screenWidthDp = width
                screenHeightDp = height
            }), R.style.Theme_LauncherRuby)
            val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
            binding.txtClockMap.text = "22:17"
            binding.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            binding.root.layout(0, 0, width, height)
            val view = binding.classicSpeedometer
            assertEquals(1f, view.resources.displayMetrics.density, 0f)
            assertEquals(font, view.resources.displayMetrics.scaledDensity, .001f)
            val value = field(view, "valueTextPaint") as Paint
            val unit = field(view, "unitTextPaint") as Paint
            val north = field(view, "compassNorthPaint") as Paint
            val case = "$width×$height/font=$font/view=${view.width}×${view.height}"
            assertTrue("Minimum digital size: $case/${value.textSize}", value.textSize >= 40f * font)
            assertTrue("Minimum heading size: $case", north.textSize >= 14f * font)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                for (inKm in listOf(true, false)) for (speed in listOf(0, 99, 180, 214)) {
                    view.setSpeedUnit(inKm)
                    view.setSpeed(speed)
                    val state = ClassicSpeedometerState.from(speed, inKm)
                    assertEquals(state.displayText, field(view, "displayText"))
                    val valueBounds = textBounds(view, state.displayText, value, "valueBaseline")
                    val unitBounds = textBounds(view, if (inKm) "km/h" else "mph", unit, "unitBaseline")
                    val viewport = RectF(view.paddingLeft.toFloat(), view.paddingTop.toFloat(),
                        (view.width - view.paddingRight).toFloat(), (view.height - view.paddingBottom).toFloat())
                    assertTrue("Digital clipping: $case/$state/$valueBounds/$viewport", viewport.contains(valueBounds))
                    assertTrue("Unit clipping: $case/$unitBounds", viewport.contains(unitBounds))
                    assertFalse("Value/unit overlap: $case", RectF.intersects(valueBounds, unitBounds))
                    assertNeedleCannotPaintOverReading(view, bitmap, valueBounds, unitBounds)
                    if (field(view, "showScaleLabels") as Boolean) {
                        val labels = field(view, "scaleLabels") as Array<*>
                        val points = field(view, "speedLabelPoints") as FloatArray
                        val paint = field(view, "scaleTextPaint") as Paint
                        for (index in labels.indices) {
                            val text = labels[index] as String
                            val half = paint.measureText(text) / 2f
                            val bounds = RectF(points[index * 2] - half, points[index * 2 + 1] + paint.ascent(),
                                points[index * 2] + half, points[index * 2 + 1] + paint.descent())
                            assertTrue("Scale clipping: $case/$bounds", viewport.contains(bounds))
                            assertFalse("Scale/digital overlap: $case", RectF.intersects(bounds, valueBounds))
                            assertFalse("Scale/unit overlap: $case", RectF.intersects(bounds, unitBounds))
                        }
                    }
                    for (bearing in 0..359 step 5) {
                        view.setBearing(bearing.toFloat())
                        view.draw(Canvas(bitmap))
                        assertCompassBounds(view, bearing.toFloat(), viewport, valueBounds, case)
                    }
                }
                view.setSpeed(null)
                assertEquals(context.getString(R.string.classic_speedometer_no_data), view.contentDescription)
                view.setSpeed(0)
                assertEquals(context.getString(R.string.classic_speedometer_value_mph, "0"), view.contentDescription)
            } finally { bitmap.recycle() }
        }
    }

    private fun assertNeedleCannotPaintOverReading(view: ClassicSpeedometerView, bitmap: Bitmap, value: RectF, unit: RectF) {
        val reading = RectF(value).apply { union(unit); inset(-1f, -1f) }
        val bounds = Rect()
        reading.roundOut(bounds)
        bounds.intersect(0, 0, view.width, view.height)
        var reference: IntArray? = null
        val fraction = view.javaClass.getDeclaredField("renderedNeedleFraction").apply { isAccessible = true }
        for (position in listOf(0f, .25f, .5f, .75f, 1f)) {
            fraction.setFloat(view, position)
            bitmap.eraseColor(0xff000000.toInt())
            view.draw(Canvas(bitmap))
            val pixels = IntArray(bounds.width() * bounds.height())
            bitmap.getPixels(pixels, 0, bounds.width(), bounds.left, bounds.top, bounds.width(), bounds.height())
            if (reference == null) reference = pixels else assertArrayEquals("Needle obscures reading at $position", reference, pixels)
        }
    }

    private fun assertCompassBounds(view: ClassicSpeedometerView, bearing: Float, viewport: RectF, value: RectF, case: String) {
        val radius = field(view, "radius") as Float
        val x = field(view, "centerX") as Float
        val y = field(view, "centerY") as Float
        val halfFov = field(view, "compassLabelHalfFov") as Float
        var visibleLabels = 0
        for (marker in ClassicCompassTapeResolver.MARKERS) {
            val delta = ClassicCompassTapeResolver.deltaDegrees(marker.headingDegrees, bearing)
            if (ClassicCompassTapeResolver.labelAlpha(delta, halfFov) == 0) continue
            visibleLabels++
            ClassicCompassTapeResolver.project(delta) { cos, sin, _ ->
                val paint = field(view, if (marker.isNorth) "compassNorthPaint" else "compassTextPaint") as Paint
                val halfWidth = paint.measureText(marker.label) / 2f
                val cy = y + sin * radius * .90f
                val baseline = cy - (paint.ascent() + paint.descent()) / 2f
                val bounds = RectF(x + cos * radius * .90f - halfWidth, baseline + paint.ascent(),
                    x + cos * radius * .90f + halfWidth, baseline + paint.descent())
                assertTrue("Heading clipping: $case/$bearing/${marker.label}/$bounds/$viewport", viewport.contains(bounds))
                assertFalse("Heading/digital overlap: $case/$bearing/${marker.label}/$bounds/$value", RectF.intersects(bounds, value))
            }
        }
        assertTrue("Available bearing has no readable heading: $case/$bearing", visibleLabels > 0)
    }

    private fun textBounds(view: ClassicSpeedometerView, text: String, paint: Paint, baselineField: String): RectF {
        val x = field(view, "centerX") as Float
        val baseline = field(view, baselineField) as Float
        val halfWidth = paint.measureText(text) / 2f
        val ink = Rect()
        paint.getTextBounds(text, 0, text.length, ink)
        return RectF(x - halfWidth, baseline + ink.top, x + halfWidth, baseline + ink.bottom)
    }

    private fun field(view: ClassicSpeedometerView, name: String): Any? = view.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }.get(view)
}

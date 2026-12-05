package com.ruben.launcherruby.ui.home.dashboard

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ClassicCompactTouchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun criticalTargetsHaveSixtyFourDpVisibleTouchAreaWithoutOverlappingOtherCards() = instrumentation.runOnMainSync {
        forEachPresentation { f ->
            val root = f.binding.root
            val volume = root.findViewById<View>(R.id.classicVolumeCard)
            val speed = bounds(root, f.binding.classicSpeedCard)
            val volumeBounds = bounds(root, volume)
            assertTrue("Volume overlaps the dial: ${f.case}", speed.bottom <= volumeBounds.top)
            for (footer in listOf(f.binding.classicConnectivityCard, f.binding.classicWeatherCard.root, f.binding.classicSafeRouteCard)) {
                assertTrue("Volume overlaps a lower card: ${f.case}", volumeBounds.bottom <= bounds(root, footer).top)
            }
            val critical = listOf(R.id.btnNav, R.id.btnSettings, R.id.btnVolumeDown, R.id.btnVolumeUp, R.id.classicVolumeSeek)
            val rectangles = critical.map { id ->
                val view = root.findViewById<View>(id)
                val visible = visibleBounds(root, view)
                assertTrue("${f.case}: $id visible width ${visible.width()}", visible.width() >= 64)
                assertTrue("${f.case}: $id visible height ${visible.height()}", visible.height() >= 64)
                assertEquals("${f.case}: $id clipped", bounds(root, view), visible)
                if (id != R.id.classicVolumeSeek) clickCorners(root, view)
                visible
            }
            rectangles.forEachIndexed { index, rect ->
                rectangles.drop(index + 1).forEach { assertFalse("Critical hitboxes overlap", Rect.intersects(rect, it)) }
            }
            for (id in listOf(R.id.btnVolumeDown, R.id.btnVolumeUp, R.id.classicVolumeSeek, R.id.txtMediaVolume)) {
                assertTrue("Volume child outside its card: ${f.case}/$id", volumeBounds.contains(bounds(root, root.findViewById(id))))
            }
            val label = root.findViewById<TextView>(R.id.txtMediaVolume)
            assertTrue("Volume label clipped: ${f.case}", label.layout.height <= label.height - label.paddingTop - label.paddingBottom)
            for (line in 0 until label.lineCount) assertEquals("Volume label ellipsized", 0, label.layout.getEllipsisCount(line))
            assertEquals("Volume label truncated", label.text.length, label.layout.getLineEnd(label.lineCount - 1))
        }
    }

    @Test fun everySecondaryActionIsReachableWhileNavigationAndSettingsStayAnchored() = instrumentation.runOnMainSync {
        forEachPresentation { f ->
            val root = f.binding.root
            val nav = root.findViewById<View>(R.id.btnNav)
            val settings = root.findViewById<View>(R.id.btnSettings)
            val fixed = listOf(nav, settings, root.findViewById<View>(R.id.btnApps))
            val initial = fixed.map { bounds(root, it) }
            for (id in listOf(R.id.btnMusic, R.id.btnPhone, R.id.btnWeb, R.id.btnHome, R.id.btnProfile)) {
                val button = root.findViewById<View>(id)
                var parent = button.parent
                while (parent is View && parent !is ScrollView) parent = parent.parent
                assertTrue("Secondary actions need standard scrolling: ${f.case}", parent is ScrollView)
                val scroll = parent as ScrollView
                assertFalse("Navigation must not scroll", descendantOf(nav, scroll))
                assertFalse("Settings must not scroll", descendantOf(settings, scroll))
                button.requestRectangleOnScreen(Rect(0, 0, button.width, button.height), true)
                assertEquals("Unreachable action ${f.case}/$id", bounds(root, button), visibleBounds(root, button))
                assertEquals("Fixed actions moved after scrolling", initial, fixed.map { bounds(root, it) })
                clickCorners(root, button)
                clickCorners(root, nav)
                clickCorners(root, settings)
            }
        }
    }

    @Test fun saveCompactLightAndDarkPreviews() = instrumentation.runOnMainSync {
        for ((width, height) in listOf(800 to 480, 1024 to 600)) {
            for (theme in listOf("Light", "Dark")) {
                val f = Fixture(width, height, 1.3f, theme, "enhanced")
                try {
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        f.binding.root.draw(Canvas(bitmap))
                        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "classic-step2").apply { mkdirs() }
                        File(folder, "${width}-${theme.lowercase()}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    } finally { bitmap.recycle() }
                } finally { f.close() }
            }
        }
    }

    private fun forEachPresentation(check: (Fixture) -> Unit) {
        for ((width, height) in listOf(800 to 480, 1024 to 600)) {
            for (font in listOf(1f, 1.3f)) for (theme in listOf("Light", "Dark")) for (quality in listOf("standard", "enhanced")) {
                val f = Fixture(width, height, font, theme, quality)
                try { check(f) } finally { f.close() }
            }
        }
    }

    private class Fixture(width: Int, height: Int, font: Float, theme: String, quality: String) {
        val case = "$width×$height/mdpi/font=$font/$theme/$quality"
        private val base = InstrumentationRegistry.getInstrumentation().targetContext
        private val context = ContextThemeWrapper(base.createConfigurationContext(Configuration(base.resources.configuration).apply {
            densityDpi = 160
            fontScale = font
            screenWidthDp = width
            screenHeightDp = height
        }), R.style.Theme_LauncherRuby)
        val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
        private val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        private val controller = HomeClassicDashboardController(context, owner.lifecycleScope, binding, HomeViews()) {}
        init {
            assertEquals(1f, context.resources.displayMetrics.density, 0f)
            assertEquals(font, context.resources.displayMetrics.scaledDensity, 0.001f)
            controller.bindShell()
            controller.onGpsStatus(com.ruben.launcherruby.ui.home.map.HomeGpsStatus.INACTIVE)
            val colors = ThemeManager.getThemeColors(theme)
            controller.applyThemeColors(colors.primary, colors.secondary, colors.accent)
            controller.renderSpeed(80)
            controller.renderWeather(WeatherUiState(tempStr = "18°", cityName = "Madrid", weatherDesc = "Despejado", iconRes = R.drawable.ic_weather_sunny))
            binding.txtClockMap.text = "22:17"
            binding.txtSongName.text = "Tu música"
            binding.txtArtistAndAlbum.text = "Artista · Álbum"
            HomeGraphicsQualityStyler.apply(binding.root, "classic", quality, colors.accent, allowEntryFeedback = false)
            binding.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            binding.root.layout(0, 0, width, height)
        }
        fun close() { controller.destroy(); owner.lifecycleScope.cancel() }
    }

    private fun descendantOf(view: View, ancestor: View): Boolean {
        var current = view.parent
        while (current is View) {
            if (current === ancestor) return true
            current = current.parent
        }
        return false
    }

    private fun bounds(root: ViewGroup, view: View): Rect = Rect().also {
        view.getDrawingRect(it)
        if (view !== root) root.offsetDescendantRectToMyCoords(view, it)
    }

    private fun visibleBounds(root: ViewGroup, view: View): Rect {
        val visible = bounds(root, view)
        var parent = view.parent
        while (parent is ViewGroup) {
            if (parent.clipChildren) {
                val clip = bounds(root, parent)
                if (parent.clipToPadding) {
                    clip.left += parent.paddingLeft; clip.top += parent.paddingTop
                    clip.right -= parent.paddingRight; clip.bottom -= parent.paddingBottom
                }
                if (!visible.intersect(clip)) return Rect()
            }
            if (parent === root) break
            parent = parent.parent
        }
        return visible
    }

    private fun clickCorners(root: ViewGroup, view: View) {
        var clicks = 0
        // Detached layout fixtures queue performClick; observe actual touch delivery instead.
        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) clicks++
            true
        }
        val rect = bounds(root, view)
        for (x in listOf(rect.left + 1f, rect.right - 1f)) for (y in listOf(rect.top + 1f, rect.bottom - 1f)) {
            val now = android.os.SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, now, action, x, y, 0)
                try { assertTrue("Touch not dispatched to ${view.id}", root.dispatchTouchEvent(event)) } finally { event.recycle() }
            }
        }
        assertEquals("Full hitbox must accept taps: ${view.id}", 4, clicks)
        view.setOnTouchListener(null)
    }
}

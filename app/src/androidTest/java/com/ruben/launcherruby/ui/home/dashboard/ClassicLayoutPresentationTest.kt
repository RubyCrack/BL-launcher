package com.ruben.launcherruby.ui.home.dashboard

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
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
import com.ruben.launcherruby.ui.home.music.HomeMusicUiController
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import kotlinx.coroutines.cancel
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ClassicLayoutPresentationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private class Owner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }
    private class Fixture(fontScale: Float) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val context = ContextThemeWrapper(base.createConfigurationContext(
            Configuration(base.resources.configuration).apply { this.fontScale = fontScale }
        ), R.style.Theme_LauncherRuby)
        val binding = ActivityHomeBinding.inflate(LayoutInflater.from(context))
        val owner = Owner()
        var refreshes = 0
        val controller = HomeClassicDashboardController(context, owner.lifecycleScope, binding, HomeViews()) { refreshes++ }
        init { controller.bindShell() }
        fun render(width: Int, height: Int, theme: String, quality: String, large: Boolean = false) {
            val colors = ThemeManager.getThemeColors(theme)
            controller.applyThemeColors(colors.primary, colors.secondary, colors.accent)
            controller.renderWeather(WeatherUiState(tempStr = if (large) "-40°" else "18°",
                weatherDesc = if (large) "Nubes · cache" else "Lluvia",
                cityName = if (large) "San Cristóbal de la Laguna" else "Madrid",
                iconRes = R.drawable.ic_weather_rain,
                sourceLabel = if (large) "CAN/CACHE" else "API", sourceColor = Color.GRAY))
            binding.txtClockMap.text = "22:17"
            binding.txtSongName.text = "VRadio"
            binding.txtArtistAndAlbum.text = "Reproduciendo"
            HomeGraphicsQualityStyler.apply(binding.root, "classic", quality, colors.accent, allowEntryFeedback = false)
            binding.root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            binding.root.layout(0, 0, width, height)
        }
        fun cleanup() { controller.destroy(); owner.lifecycleScope.cancel() }
    }
    private fun bounds(root: View, view: View): Rect = Rect(0, 0, view.width, view.height).also {
        (root as android.view.ViewGroup).offsetDescendantRectToMyCoords(view, it)
    }

    @Test fun incompleteSurfaceStillMeasuresWithEitherChildMissing() = instrumentation.runOnMainSync {
        val context = instrumentation.targetContext
        for (childId in listOf(R.id.classicMusicCard, R.id.txtClockMap)) {
            val surface = ClassicMainSurface(context, null)
            surface.addView(View(context).apply { id = childId }, LayoutParams(32, 32))
            surface.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY))
            assertEquals(360, surface.measuredHeight)
            assertEquals(32, surface.getChildAt(0).measuredHeight)
        }
    }

    @Test fun unboundedHeightRestoresStandardHeaderAfterCompactMeasure() = instrumentation.runOnMainSync {
        val f = Fixture(1f)
        try {
            val b = f.binding
            val density = f.context.resources.displayMetrics.density
            val width = View.MeasureSpec.makeMeasureSpec((800 * density).toInt(), View.MeasureSpec.EXACTLY)
            b.classicMainSurface.measure(width, View.MeasureSpec.makeMeasureSpec((360 * density).toInt(), View.MeasureSpec.EXACTLY))
            assertEquals(LayoutParams.PARENT_ID, (b.classicMusicCard.layoutParams as LayoutParams).topToTop)
            b.classicMainSurface.measure(width, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            assertEquals(R.id.txtClockMap, (b.classicMusicCard.layoutParams as LayoutParams).topToBottom)
            assertEquals(LayoutParams.PARENT_ID, (b.txtClockMap.layoutParams as LayoutParams).startToStart)
        } finally { f.cleanup() }
    }

    @Test fun threeCardsAndLargerCenteredClockFitAcrossSizesThemesAndFontScale() {
        instrumentation.runOnMainSync {
            for (font in listOf(1f, 1.3f)) {
                val f = Fixture(font)
                try {
                    for ((w, h) in listOf(1024 to 600, 1280 to 720)) {
                        for (theme in listOf("Dark", "Light", "Sky Glass", "Rose Dusk", "Arctic Drive", "Emerald Night", "Midnight Drive")) {
                            for (quality in listOf("standard", "enhanced")) {
                                val density = f.context.resources.displayMetrics.density
                                f.render((w * density).toInt(), (h * density).toInt(), theme, quality, large = true)
                                val b = f.binding
                                val cards = listOf(b.classicConnectivityCard, b.classicWeatherCard.root, b.classicSafeRouteCard)
                                    .map { bounds(b.root, it) }
                                assertTrue(cards[0].right < cards[1].left && cards[1].right < cards[2].left)
                                assertTrue(cards.all { it.top == cards[0].top && it.bottom == cards[0].bottom })
                                val clock = bounds(b.root, b.txtClockMap)
                                val main = bounds(b.root, b.classicMainSurface)
                                assertTrue(abs(clock.centerX() - main.centerX()) <= 2)
                                assertTrue(b.txtClockMap.textSize >= android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 33f, f.context.resources.displayMetrics))
                                for (row in listOf(b.rowBluetooth, b.rowWifi, b.rowGps)) {
                                    assertTrue("Connectivity touch height: ${row.height}", row.height >= 48 * f.context.resources.displayMetrics.density)
                                }
                                for (view in listOf(b.classicWeatherCard.imgWeatherIcon, b.classicWeatherCard.txtWeatherTemperature, b.classicWeatherCard.txtWeatherCity, b.classicWeatherCard.txtWeatherSource, b.classicWeatherCard.txtWeatherDescription)) {
                                    assertTrue("Weather child outside card: ${view.id}", cards[1].contains(bounds(b.root, view)))
                                }
                                assertTrue(b.classicWeatherCard.txtWeatherTemperature.textSize >= android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 34f, f.context.resources.displayMetrics))
                                val hero = b.classicWeatherCard.imgWeatherIcon.parent as View
                                assertTrue(abs(bounds(b.root, hero).centerX() - cards[1].centerX()) <= 2)
                                assertEquals((58 * f.context.resources.displayMetrics.density).toInt(), b.classicWeatherCard.imgWeatherIcon.width)
                                val icon = bounds(b.root, b.classicWeatherCard.imgWeatherIcon)
                                val temperature = bounds(b.root, b.classicWeatherCard.txtWeatherTemperature)
                                assertEquals((8 * f.context.resources.displayMetrics.density).toInt(), temperature.left - icon.right)
                                assertTrue(abs(icon.centerY() - temperature.centerY()) <= 1)
                                assertTrue(bounds(b.root, b.classicWeatherCard.txtWeatherCity).top >= bounds(b.root, b.classicWeatherCard.txtWeatherTemperature).bottom)
                                assertTrue(bounds(b.root, b.classicWeatherCard.txtWeatherSource).top >= bounds(b.root, b.classicWeatherCard.txtWeatherCity).bottom)
                                for (text in listOf(b.txtClockMap, b.classicWeatherCard.txtWeatherTemperature, b.classicWeatherCard.txtWeatherCity, b.classicWeatherCard.txtWeatherSource, b.classicWeatherCard.txtWeatherDescription)) {
                                    assertTrue("Text clipped vertically: ${text.id}, ${text.layout.height}/${text.height}, $theme/$quality/$font", text.layout.height <= text.height - text.paddingTop - text.paddingBottom)
                                }
                            }
                        }
                    }
                } finally { f.cleanup() }
            }
        }
    }

    @Test fun compactConnectivityKeepsEveryRowReachableAt48Dp() = instrumentation.runOnMainSync {
        val f = Fixture(1.3f)
        try {
            val density = f.context.resources.displayMetrics.density
            f.render((800 * density).toInt(), (360 * density).toInt(), "Dark", "standard")
            val b = f.binding
            assertTrue(b.connectivityContainer.canScrollVertically(1))
            for (row in listOf(b.rowBluetooth, b.rowWifi, b.rowGps)) {
                assertTrue(row.height >= 48 * density)
                row.requestRectangleOnScreen(Rect(0, 0, row.width, row.height), true)
                val visible = Rect()
                assertTrue(row.getLocalVisibleRect(visible))
                assertEquals(row.height, visible.height())
            }
        } finally { f.cleanup() }
    }

    @Test fun weatherRefreshLivesOnlyInWeatherCardAndSourceChangesRemainVisible() {
        instrumentation.runOnMainSync {
            val f = Fixture(1f)
            try {
                f.render(1024, 600, "Dark", "standard")
                assertTrue(f.binding.classicWeatherCard.root.performClick())
                f.binding.classicConnectivityCard.performClick()
                assertEquals(1, f.refreshes)
                f.controller.renderWeather(WeatherUiState(tempStr = "59°", cityName = "Madrid",
                    sourceLabel = "CAN", sourceColor = Color.CYAN, staleAlpha = 0.62f))
                assertEquals("59°", f.binding.classicWeatherCard.txtWeatherTemperature.text.toString())
                assertEquals("CAN", f.binding.classicWeatherCard.txtWeatherSource.text.toString())
                assertEquals(Color.CYAN, f.binding.classicWeatherCard.txtWeatherSource.currentTextColor)
                assertEquals(0.62f, f.binding.classicWeatherCard.txtWeatherTemperature.alpha, 0f)
            } finally { f.cleanup() }
        }
    }

    @Test fun enlargedHeaderPreservesRadioAndAllMusicProgressViewports() {
        instrumentation.runOnMainSync {
            for (font in listOf(1f, 1.3f)) {
                val f = Fixture(font)
                try {
                    val b = f.binding
                    val music = HomeMusicUiController().apply {
                        bindViews(HomeMusicUiController.MusicViews(b.musicProgress, b.musicProgressBlock,
                            b.musicProgressRing, b.progressContainer, b.cardAlbum, b.txtTimeCurrent,
                            b.txtTimeTotal, b.btnPlayPause, b.controlsLayout, b.btnPrev, b.btnNext,
                            b.btnSelectorMusica), false)
                    }
                    val density = f.context.resources.displayMetrics.density
                    val viewports = listOf(1024 to 600, 1280 to 720, 800 to 360, 800 to 480).map { (w, h) ->
                        (w * density).toInt() to (h * density).toInt()
                    }
                    for ((w, h) in viewports) {
                        for (style in listOf("line", "block", "ring", "radio")) {
                            val radio = style == "radio"
                            music.updateControls(radio, false, true, if (radio) "line" else style,
                                if (radio) 0 else 180000, true, false)
                            b.radioWaveView.visibility = if (radio) View.VISIBLE else View.GONE
                            b.txtThermalWarningGlobal.visibility = View.VISIBLE
                            b.txtThermalWarningGlobal.text = "THERMAL"
                            f.render(w, h, "Dark", "standard")
                            val clock = bounds(b.root, b.txtClockMap)
                            val card = bounds(b.root, b.classicMusicCard)
                            assertFalse("Clock overlaps music at $w×$h", Rect.intersects(clock, card))
                            assertFalse(Rect.intersects(clock, bounds(b.root, b.txtThermalWarningGlobal)))
                            if (h >= 480 * density) {
                                assertTrue(abs(clock.centerX() - bounds(b.root, b.classicMainSurface).centerX()) <= 2)
                            }
                            val controls = bounds(b.root, b.controlsLayout)
                            val buttons = listOf(b.btnShuffle, b.btnPrev, b.btnPlayPause, b.btnNext, b.btnRepeat)
                                .filter { it.visibility == View.VISIBLE }.map { bounds(b.root, it) }
                            buttons.forEachIndexed { index, button ->
                                assertTrue("$w×$h/$style/$font $button", card.contains(button) &&
                                    button.width() >= 56 * density && button.height() >= 56 * density)
                                assertFalse("$w×$h/$style/$font $buttons", buttons.drop(index + 1).any { Rect.intersects(button, it) })
                            }
                            for (metadata in listOf(b.cardAlbum, b.txtSongName, b.txtArtistAndAlbum, b.classicNextTrackSlot)) {
                                if (metadata.visibility != View.VISIBLE) continue
                                assertFalse("$w×$h/$style/$font controls $controls overlap ${bounds(b.root, metadata)}",
                                    Rect.intersects(controls, bounds(b.root, metadata)))
                            }
                            if (style == "line" || style == "block") {
                                val progress = if (style == "line") b.musicProgress else b.musicProgressBlock
                                val progressBounds = bounds(b.root, progress)
                                for (metadata in listOf(b.cardAlbum, b.txtSongName, b.txtArtistAndAlbum, b.classicNextTrackSlot)) {
                                    if (metadata.visibility != View.VISIBLE) continue
                                    assertFalse("$w×$h/$style/$font progress $progressBounds overlaps ${metadata.resources.getResourceEntryName(metadata.id)} ${bounds(b.root, metadata)}",
                                        Rect.intersects(progressBounds, bounds(b.root, metadata)))
                                }
                            }
                            if (radio) assertTrue("$w×$h/$font wave ${bounds(b.root, b.radioWaveView)}, album ${bounds(b.root, b.cardAlbum)}, controls ${bounds(b.root, b.controlsLayout)}",
                                b.radioWaveView.height >= 16)
                        }
                    }
                } finally { f.binding.btnSelectorMusica.setPlaying(false); f.cleanup() }
            }
        }
    }

    @Test fun switchingToMinimalAndBackRestoresTheShortHeader() = instrumentation.runOnMainSync {
        val f = Fixture(1.3f)
        try {
            val b = f.binding
            val density = f.context.resources.displayMetrics.density
            fun render() = f.render((800 * density).toInt(), (360 * density).toInt(), "Dark", "standard")
            render()
            val music = bounds(b.root, b.classicMusicCard)
            val clock = bounds(b.root, b.txtClockMap)
            assertTrue(music.right <= clock.left)
            for (obd in listOf(false, true)) {
                f.controller.setMinimal(true, showObd = obd)
                render()
                assertTrue(abs(bounds(b.root, b.txtClockMap).centerX() - bounds(b.root, b.classicMainSurface).centerX()) <= 2)
                assertTrue(bounds(b.root, b.classicMusicCard).top >= bounds(b.root, b.txtClockMap).bottom)
                f.controller.setMinimal(false)
                render()
                assertEquals(music, bounds(b.root, b.classicMusicCard))
                assertEquals(clock, bounds(b.root, b.txtClockMap))
            }
        } finally { f.cleanup() }
    }

    @Test fun saveClassicLayoutPreviews() {
        instrumentation.runOnMainSync {
            val f = Fixture(1f)
            try {
                for ((theme, quality, name) in listOf(Triple("Dark", "standard", "classic-layout-dark.png"),
                    Triple("Light", "enhanced", "classic-layout-light.png"))) {
                    f.render(1280, 720, theme, quality)
                    val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
                    try {
                        f.binding.root.draw(Canvas(bitmap))
                        FileOutputStream(File(f.base.getExternalFilesDir(null), name)).use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                    } finally { bitmap.recycle() }
                }
            } finally { f.cleanup() }
        }
    }
}

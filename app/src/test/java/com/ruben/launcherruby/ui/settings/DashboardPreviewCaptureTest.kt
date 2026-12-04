package com.ruben.launcherruby.ui.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.ActivityHomeCardBinding
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.WeatherUiState
import com.ruben.launcherruby.ui.home.dashboard.HomeCardDashboardController
import com.ruben.launcherruby.ui.home.dashboard.HomeClassicDashboardController
import com.ruben.launcherruby.ui.home.dashboard.HomePerformanceDashboardController
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import com.ruben.launcherruby.ui.home.theme.HomeGraphicsQualityStyler
import kotlinx.coroutines.cancel
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/** Regenerate packaged examples from real layouts; no MapView, telemetry or app sessions. */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28], application = android.app.Application::class, qualifiers = "w1280dp-h720dp-mdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class DashboardPreviewCaptureTest {
    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    @Test fun exportAllDashboardThemeAndStyleExamples() {
        val output = File("build/outputs/dashboard-previews")
        val themes = ThemeManager.themeNames
        for (dashboard in listOf("classic", "card", "performance")) for (theme in themes) {
            for (quality in listOf("standard", "enhanced", "minimal")) run {
                val base = org.robolectric.RuntimeEnvironment.getApplication()
                val config = android.content.res.Configuration(base.resources.configuration).apply {
                    densityDpi = 160
                    fontScale = 1f
                }
                val context = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_LauncherRuby)
                val inflater = LayoutInflater.from(context)
                val views = HomeViews()
                val owner = Owner()
                val controller = when (dashboard) {
                    "classic" -> HomeClassicDashboardController(context, owner.lifecycleScope,
                        ActivityHomeBinding.inflate(inflater), views) {}
                    "card" -> HomeCardDashboardController(ActivityHomeCardBinding.inflate(inflater), views, {}, {}, {}, {}, {})
                    else -> HomePerformanceDashboardController(ActivityHomePerformanceBinding.inflate(inflater), views, TripComputer())
                }
                try {
                    controller.bindShell()
                    (controller as? HomePerformanceDashboardController)?.bindGauges()
                    val colors = ThemeManager.getThemeColors(theme)
                    val root = controller.root
                    val accents = listOfNotNull(views.btnHome, views.musicProgress, views.musicProgressBlock,
                        views.musicProgressRing, views.navProgressBar) +
                        if (theme == "Sport Red") emptyList() else listOfNotNull(views.txtVelocidad, views.txtKmh)
                    ThemeManager.applyTheme(theme, views.animatedBackground, views.backgroundGradient, accents)
                    (controller as? HomeClassicDashboardController)?.applyThemeColors(colors.primary, colors.secondary, colors.accent)
                    (controller as? HomeClassicDashboardController)?.setMinimal(quality == "minimal", showObd = false)
                    (controller as? HomeClassicDashboardController)?.setMinimalSurfaceTone(
                        quality == "minimal" && ThemeManager.isLightColor(colors.primary)
                    )
                    // Card's image demonstrates its controls with the optional map disabled.
                    (controller as? HomeCardDashboardController)?.setMapSurfaceEnabled(false)
                    controller.renderTelemetry(com.ruben.launcherruby.ui.home.TelemetryUiState(), 1000L)
                    controller.renderWeather(WeatherUiState(tempStr = "18°", cityName = "Madrid",
                        weatherDesc = "Despejado", textoCorto = "18° Despejado", sourceLabel = "EJEMPLO", iconRes = R.drawable.ic_weather_sunny))
                    views.txtClock?.text = "12:30"
                    views.txtSongName?.text = "Tu música"
                    views.txtArtistAndAlbum?.text = "Artista · Álbum"
                    views.imgAlbum?.setImageResource(R.drawable.ic_music_note)
                    root.findViewById<TextView>(R.id.txtTitleCruise)?.text = "Tu música"
                    root.findViewById<TextView>(R.id.txtArtistCruise)?.text = "Artista · Álbum"
                    views.musicAnimatedBackground?.setColores(colors.primary, colors.secondary)
                    HomeGraphicsQualityStyler.apply(
                        root, dashboard, quality, colors.accent,
                        allowEntryFeedback = false,
                        primaryColor = colors.primary,
                        secondaryColor = colors.secondary
                    )
                    val neonEnabled = quality != "minimal" && com.ruben.launcherruby.core.prefs.Prefs.Default.NEON_GLOW_ON
                    val metalEnabled = quality != "minimal" && com.ruben.launcherruby.core.prefs.Prefs.Default.METAL_GLOW_ON
                    views.tachoViewCard?.isNeonGlowEnabled = neonEnabled
                    (controller as? HomePerformanceDashboardController)?.applyVisualEffects(
                        neon = neonEnabled,
                        metal = metalEnabled
                    )
                    root.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
                    root.layout(0, 0, 1280, 720)
                    val full = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(full)
                    root.draw(canvas)
                    val scaled = Bitmap.createScaledBitmap(full, 640, 360, true)
                    try {
                        val folder = File(output, theme.lowercase(Locale.ROOT).replace(' ', '_')).apply { mkdirs() }
                        File(folder, "${dashboard}_${quality}.webp").outputStream().use {
                            @Suppress("DEPRECATION")
                            assertTrue(scaled.compress(Bitmap.CompressFormat.WEBP, 88, it))
                        }
                    } finally { scaled.recycle(); full.recycle() }
                } finally { controller.destroy(); owner.lifecycleScope.cancel() }
            }
        }
        assertTrue(output.walkTopDown().count { it.extension == "webp" } == 81)
    }
}

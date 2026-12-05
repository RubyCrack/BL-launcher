package com.ruben.launcherruby.ui.home.theme

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import com.google.android.material.card.MaterialCardView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.theme.ThemeManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMatteSurfaceTest {
    private data class Dashboard(val name: String, val layout: Int, val card: Int, val overlay: Int)

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun performanceMinimalKeepsTheNeedleVisibleOverTheDarkBackgroundWithLightTheme() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val root = LayoutInflater.from(context).inflate(R.layout.activity_home_performance, null)
        val colors = ThemeManager.getThemeColors("Light")
        HomeGraphicsQualityStyler.apply(root, "performance", "minimal", colors.accent,
            allowEntryFeedback = false, primaryColor = colors.primary, secondaryColor = colors.secondary)
        val gauge = root.findViewById<View>(R.id.gaugeLoad)
        val size = View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY)
        gauge.measure(size, size)
        gauge.layout(0, 0, 160, 160)

        val bitmap = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        try {
            gauge.draw(Canvas(bitmap))
            assertEquals(Color.WHITE, bitmap.getPixel(80, 80))
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun enhancedSurfacesKeepFineNeutralBordersAndNoGlassAfterStyleSwitches() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        for ((dashboard, layout, cardId, overlayId) in listOf(
            Dashboard("classic", R.layout.activity_home, R.id.classicMusicCard, R.id.classicSpeedGlassOverlay),
            Dashboard("card", R.layout.activity_home_card, R.id.musicWidget, R.id.cardWeatherGlassOverlay)
        )) {
            val root = LayoutInflater.from(context).inflate(layout, null)
            val card = root.findViewById<MaterialCardView>(cardId)
            for (quality in listOf("enhanced", "standard", "enhanced")) {
                HomeGraphicsQualityStyler.apply(root, dashboard, quality, 0xFFFF00FF.toInt(), allowEntryFeedback = false)
                assertEquals(View.GONE, root.findViewById<View>(overlayId).visibility)
                if (quality == "enhanced") {
                    assertEquals((context.resources.displayMetrics.density + 0.5f).toInt(), card.strokeWidth)
                    val expectedRim = androidx.core.graphics.ColorUtils.setAlphaComponent(
                        androidx.core.graphics.ColorUtils.blendARGB(Color.WHITE, 0xFFFF00FF.toInt(), 0.35f),
                        0x42
                    )
                    assertEquals(expectedRim, card.strokeColor)
                }
                if (dashboard == "card") {
                    assertEquals(Color.TRANSPARENT, card.cardBackgroundColor.defaultColor)
                }
            }
        }
    }

    @Test fun cardMusicWidgetReactsWhenAnimatedBackdropTogglesWithoutQualityChange() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val root = LayoutInflater.from(context).inflate(R.layout.activity_home_card, null)
        val card = root.findViewById<MaterialCardView>(R.id.musicWidget)
        val backdrop = root.findViewById<View>(R.id.musicAnimatedBackground)

        backdrop.visibility = View.VISIBLE
        HomeGraphicsQualityStyler.apply(root, "card", "enhanced", 0xFFFF00FF.toInt(), allowEntryFeedback = false)
        assertEquals(Color.TRANSPARENT, card.cardBackgroundColor.defaultColor)

        backdrop.visibility = View.GONE
        HomeGraphicsQualityStyler.apply(root, "card", "enhanced", 0xFFFF00FF.toInt(), allowEntryFeedback = false)
        assertNotEquals(Color.TRANSPARENT, card.cardBackgroundColor.defaultColor)

        backdrop.visibility = View.VISIBLE
        HomeGraphicsQualityStyler.apply(root, "card", "enhanced", 0xFFFF00FF.toInt(), allowEntryFeedback = false)
        assertEquals(Color.TRANSPARENT, card.cardBackgroundColor.defaultColor)
    }

    @Test fun homeButtonIconTintEnsuresContrastAcrossDarkAndBrightThemeAccents() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val root = LayoutInflater.from(context).inflate(R.layout.activity_home_card, null)
        val btnHome = root.findViewById<android.widget.ImageView>(R.id.btnHome)

        HomeGraphicsQualityStyler.apply(root, "card", "standard", 0xFF00E5FF.toInt(), allowEntryFeedback = false)
        assertEquals(0xFF111111.toInt(), androidx.core.widget.ImageViewCompat.getImageTintList(btnHome)?.defaultColor)

        HomeGraphicsQualityStyler.apply(root, "card", "standard", 0xFF2962FF.toInt(), allowEntryFeedback = false)
        assertEquals(Color.WHITE, androidx.core.widget.ImageViewCompat.getImageTintList(btnHome)?.defaultColor)
    }

    @Test fun performanceMinimalAndArtworkAccentApplyWithoutBreakingSurfaces() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
        val root = LayoutInflater.from(context).inflate(R.layout.activity_home_performance, null)
        val btnHome = root.findViewById<android.widget.ImageView>(R.id.btnHome)

        HomeGraphicsQualityStyler.apply(
            root = root,
            dashboardType = "performance",
            quality = "enhanced",
            accentColor = 0xFF00E5FF.toInt(),
            artworkAccentColor = 0xFF882244.toInt(),
            allowEntryFeedback = false,
            primaryColor = 0xFF0A192F.toInt(),
            secondaryColor = 0xFF020C1B.toInt()
        )
        assertNotEquals(0, androidx.core.widget.ImageViewCompat.getImageTintList(btnHome)?.defaultColor)

        HomeGraphicsQualityStyler.apply(
            root = root,
            dashboardType = "performance",
            quality = "minimal",
            accentColor = 0xFF2962FF.toInt(),
            allowEntryFeedback = false,
            primaryColor = Color.WHITE,
            secondaryColor = 0xFFE0E5EC.toInt()
        )
        assertNotNull(root.findViewById<View>(R.id.tachoViewPerformance).background)
    }
}

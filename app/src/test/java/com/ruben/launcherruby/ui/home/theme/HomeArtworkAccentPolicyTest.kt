package com.ruben.launcherruby.ui.home.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeArtworkAccentPolicyTest {

    @Test
    fun whiteAndNearWhiteDominantsUseNeutralSilverInsteadOfThemeFallback() {
        val roseFallback = 0xFFFF2A75.toInt()
        val silver = 0xFFB8C1CA.toInt()

        assertEquals(silver, HomeArtworkAccentPolicy.resolve(0xFFFFFFFF.toInt(), roseFallback))
        assertEquals(silver, HomeArtworkAccentPolicy.resolve(0xFFF8F6F4.toInt(), roseFallback))
        assertEquals(silver, HomeArtworkAccentPolicy.resolve(0xFFE6E5E4.toInt(), roseFallback))
    }

    @Test
    fun missingDominantRestoresSelectedThemeAccent() {
        val themeAccent = 0xFFFFAB00.toInt()

        assertEquals(themeAccent, HomeArtworkAccentPolicy.resolve(null, themeAccent))
        assertEquals(themeAccent, HomeArtworkAccentPolicy.resolveBundle(null, null, themeAccent).homeButton)
    }

    @Test
    fun whiteHomeIconKeepsMinimumContrastOnBrightArtworkAccents() {
        val themeAccent = 0xFFFF2A75.toInt()
        val whiteCover = 0xFFFFFFFF.toInt()
        val silverAccent = 0xFFB8C1CA.toInt()
        val cyanCover = 0xFF00E5FF.toInt()

        assertEquals(silverAccent, HomeArtworkAccentPolicy.resolve(whiteCover, themeAccent))
        listOf(whiteCover, silverAccent, cyanCover).forEach { artworkColor ->
            val buttonAccent = HomeArtworkAccentPolicy.resolveBundle(artworkColor, null, themeAccent).homeButton
            assertTrue(
                "white icon contrast for #${buttonAccent.toUInt().toString(16)} must be at least 4.5:1",
                whiteContrastRatio(buttonAccent) >= 4.5
            )
        }
    }

    @Test
    fun nearBlackDominantIsLiftedToAVisibleMutedAccent() {
        val darkAccent = HomeArtworkAccentPolicy.resolve(0xFF050509.toInt(), 0xFFFF2A75.toInt())
        val red = darkAccent ushr 16 and 0xFF
        val green = darkAccent ushr 8 and 0xFF
        val blue = darkAccent and 0xFF
        val luminance = 0.299 * red + 0.587 * green + 0.114 * blue

        assertEquals(0xFF000000.toInt(), darkAccent and 0xFF000000.toInt())
        assertTrue(luminance >= 126.0)
    }

    @Test
    fun saturatedDominantColorIsPreserved() {
        val coverColor = 0xFF2779C6.toInt()

        assertEquals(coverColor, HomeArtworkAccentPolicy.resolve(coverColor, 0xFFFF2A75.toInt()))
    }

    @Test
    fun darkOrNeutralDominantUsesChromaticVibrantSwatchWhenAvailable() {
        val themeAccent = 0xFFFF2A75.toInt()
        val darkNeutralDominant = 0xFF171B1E.toInt()
        val orangeVibrantSwatch = 0xFFFF7A00.toInt()

        assertEquals(
            orangeVibrantSwatch,
            HomeArtworkAccentPolicy.resolve(darkNeutralDominant, themeAccent, orangeVibrantSwatch)
        )
        assertEquals(
            0xFFB8C1CA.toInt(),
            HomeArtworkAccentPolicy.resolve(0xFFFFFFFF.toInt(), themeAccent, orangeVibrantSwatch)
        )
        assertEquals(
            0xFF77838F.toInt(),
            HomeArtworkAccentPolicy.resolve(darkNeutralDominant, themeAccent, null)
        )
    }

    @Test
    fun darkDecorativeAccentUsesWhiteTextWhenAccentCannotMeetContrast() {
        val darkSlate = 0xFF77838F.toInt()
        val darkWidgetSurface = 0xFF454545.toInt()
        val textColor = HomeArtworkAccentPolicy.decorativeTextColor(darkSlate)

        assertEquals(android.graphics.Color.WHITE, textColor)
        assertTrue(contrastRatio(textColor, darkWidgetSurface) >= 4.5)

        val silver = 0xFFB8C1CA.toInt()
        val silverTextColor = HomeArtworkAccentPolicy.decorativeTextColor(silver)
        assertTrue(contrastRatio(silverTextColor, darkWidgetSurface) >= 4.5)
    }

    @Test
    fun darkChromaticDominantsAreLiftedWithoutLosingTheirHue() {
        val redAccent = HomeArtworkAccentPolicy.resolve(0xFFA00000.toInt(), 0xFFFF2A75.toInt())
        val red = redAccent ushr 16 and 0xFF
        val green = redAccent ushr 8 and 0xFF
        val blue = redAccent and 0xFF
        assertTrue("dark red cover should stay recognizably red", red > green * 2 && red > blue * 2)
        assertTrue("dark red cover should be lifted", red >= 200)

        val blueAccent = HomeArtworkAccentPolicy.resolve(0xFF00003A.toInt(), 0xFFFF2A75.toInt())
        val blueAccentBlue = blueAccent and 0xFF
        val blueAccentRed = blueAccent ushr 16 and 0xFF
        val blueAccentGreen = blueAccent ushr 8 and 0xFF
        assertTrue(
            "dark blue cover should stay recognizably blue",
            blueAccentBlue > blueAccentRed * 2 && blueAccentBlue > blueAccentGreen * 2
        )
        assertTrue("dark blue cover should be lifted", blueAccentBlue >= 200)

        val darkAmberAccent = HomeArtworkAccentPolicy.resolve(0xFF5A4A00.toInt(), 0xFFFF2A75.toInt())
        val amberRed = darkAmberAccent ushr 16 and 0xFF
        val amberGreen = darkAmberAccent ushr 8 and 0xFF
        val amberBlue = darkAmberAccent and 0xFF
        val amberLuminance = 0.299 * amberRed + 0.587 * amberGreen + 0.114 * amberBlue
        assertTrue("lifted amber stays within the weighted channel luminance cap", amberLuminance <= 160.0)
    }

    @Test
    fun cardRpmSurfaceFollowsArtworkAndClearsWhenArtworkIsMissing() {
        val greenArtwork = 0xFF00C853.toInt()

        assertEquals(0x00000000, HomeArtworkAccentPolicy.rpmSurfaceColor(null))
        val surface = HomeArtworkAccentPolicy.rpmSurfaceColor(greenArtwork)
        assertTrue(surface != 0x00000000)
        assertTrue(
            "album green should be visible in the dark RPM surface",
            (surface ushr 8 and 0xFF) > (surface ushr 16 and 0xFF)
        )
    }

    @Test
    fun weatherArtworkTintPreservesWeatherAlphaAndWarmColdCues() {
        val coldBackground = 0xE00A1A30.toInt()
        val warmBackground = 0xE02B1208.toInt()
        val greenArtwork = 0xFF43A047.toInt()

        assertEquals(coldBackground, HomeArtworkAccentPolicy.weatherBackgroundColor(coldBackground, null))
        val tintedCold = HomeArtworkAccentPolicy.weatherBackgroundColor(coldBackground, greenArtwork)
        val tintedWarm = HomeArtworkAccentPolicy.weatherBackgroundColor(warmBackground, greenArtwork)

        assertEquals(coldBackground ushr 24 and 0xFF, tintedCold ushr 24 and 0xFF)
        assertEquals(warmBackground ushr 24 and 0xFF, tintedWarm ushr 24 and 0xFF)
        assertTrue("cold cue stays bluer than red", (tintedCold and 0xFF) > (tintedCold ushr 16 and 0xFF))
        assertTrue("warm cue stays redder than blue", (tintedWarm ushr 16 and 0xFF) > (tintedWarm and 0xFF))
        assertTrue("weather strip receives a visible album tint", tintedCold != coldBackground && tintedWarm != warmBackground)
    }

    private fun whiteContrastRatio(backgroundColor: Int): Double =
        1.05 / (relativeLuminance(backgroundColor) + 0.05)

    private fun contrastRatio(firstColor: Int, secondColor: Int): Double {
        val first = relativeLuminance(firstColor)
        val second = relativeLuminance(secondColor)
        return (maxOf(first, second) + 0.05) / (minOf(first, second) + 0.05)
    }

    private fun relativeLuminance(color: Int): Double =
        0.2126 * linearize(color ushr 16 and 0xFF) +
            0.7152 * linearize(color ushr 8 and 0xFF) +
            0.0722 * linearize(color and 0xFF)

    private fun linearize(channel: Int): Double {
        val encoded = channel / 255.0
        return if (encoded <= 0.04045) {
            encoded / 12.92
        } else {
            Math.pow((encoded + 0.055) / 1.055, 2.4)
        }
    }
}

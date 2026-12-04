package com.ruben.launcherruby.ui.home.theme

import android.graphics.Color
import com.ruben.launcherruby.core.theme.ContrastMath

/** Keeps bright neutral cover art visible as a silver accent on dark dashboard surfaces. */
internal object HomeArtworkAccentPolicy {
    private const val WEATHER_ARTWORK_BLEND = 0.18
    private const val RPM_SURFACE_ARTWORK_BLEND = 0.28
    private const val RPM_SURFACE_BASE = 0xFF10151D.toInt()
    private const val TRANSPARENT = 0x00000000
    private const val NEAR_WHITE_MIN_CHANNEL = 224
    private const val NEAR_WHITE_MAX_CHANNEL_SPREAD = 24
    private const val DARK_ACCENT_LUMINANCE = 96.0
    private const val DARK_DOMINANT_MAX_LUMINANCE = 148.0
    private const val LOW_SATURATION_CHANNEL_SPREAD = 28
    private const val CHROMATIC_SWATCH_MIN_SPREAD = 32
    private const val MAX_LIFTED_ARTWORK_LUMINANCE = 160.0
    private const val DARK_CHROMATIC_TARGET_CHANNEL = 220
    private const val NEAR_BLACK_MAX_CHANNEL = 18
    private const val WHITE_ICON_MIN_CONTRAST_RATIO = 4.5
    private const val MAX_WHITE_ICON_BACKGROUND_LUMINANCE =
        (1.05 / WHITE_ICON_MIN_CONTRAST_RATIO) - 0.05
    private const val RGB_SCALE_SEARCH_ITERATIONS = 24
    private const val DARK_WIDGET_REFERENCE = 0xFF454545.toInt()
    private const val SILVER_ACCENT = 0xFFB8C1CA.toInt()
    private const val DARK_ARTWORK_NEUTRAL = 0xFF77838F.toInt()

    data class ResolvedAccents(
        val surface: Int,
        val decorativeText: Int,
        val homeButton: Int
    )

    fun resolveBundle(dominantColor: Int?, vibrantColor: Int?, themeAccent: Int): ResolvedAccents {
        val surface = resolve(dominantColor, themeAccent, vibrantColor)
        return ResolvedAccents(
            surface = surface,
            decorativeText = decorativeTextColor(surface),
            homeButton = if (dominantColor == null) themeAccent else darkenForWhiteForeground(surface)
        )
    }

    fun buttonAccent(dominantColor: Int?, vibrantColor: Int?, themeAccent: Int): Int {
        if (dominantColor == null) return themeAccent
        return darkenForWhiteForeground(resolve(dominantColor, themeAccent, vibrantColor))
    }

    fun rpmSurfaceColor(artworkAccentColor: Int?): Int =
        artworkAccentColor?.let { blendColor(RPM_SURFACE_BASE, it, RPM_SURFACE_ARTWORK_BLEND) }
            ?: TRANSPARENT

    /** Tints weather only slightly and keeps its original warm/cold color cue and alpha. */
    fun weatherBackgroundColor(weatherColor: Int, artworkAccentColor: Int?): Int {
        if (artworkAccentColor == null) return weatherColor
        val opaqueWeather = (weatherColor and 0x00FFFFFF) or 0xFF000000.toInt()
        val blended = blendColor(opaqueWeather, artworkAccentColor, WEATHER_ARTWORK_BLEND)
        return (weatherColor and 0xFF000000.toInt()) or (blended and 0x00FFFFFF)
    }

    private fun blendColor(first: Int, second: Int, fraction: Double): Int {
        fun blendChannel(shift: Int): Int {
            val from = first ushr shift and 0xFF
            val to = second ushr shift and 0xFF
            return (from * (1.0 - fraction) + to * fraction + 0.5).toInt()
        }
        return (first and 0xFF000000.toInt()) or
            (blendChannel(16) shl 16) or
            (blendChannel(8) shl 8) or
            blendChannel(0)
    }

    fun resolve(dominantColor: Int?, themeAccent: Int, vibrantColor: Int? = null): Int {
        val dominant = dominantColor ?: return themeAccent
        val dominantRed = dominant ushr 16 and 0xFF
        val dominantGreen = dominant ushr 8 and 0xFF
        val dominantBlue = dominant and 0xFF
        val dominantLuminance = weightedLuminance(dominantRed, dominantGreen, dominantBlue)
        val dominantSpread = maxOf(dominantRed, dominantGreen, dominantBlue) -
            minOf(dominantRed, dominantGreen, dominantBlue)
        val minDominantChannel = minOf(dominantRed, dominantGreen, dominantBlue)
        if (minDominantChannel >= NEAR_WHITE_MIN_CHANNEL &&
            dominantSpread <= NEAR_WHITE_MAX_CHANNEL_SPREAD
        ) {
            return SILVER_ACCENT
        }

        val vibrantSpread = vibrantColor?.let(::channelSpread) ?: 0
        val shouldUseVibrant =
            (dominantLuminance < DARK_DOMINANT_MAX_LUMINANCE ||
                dominantSpread <= LOW_SATURATION_CHANNEL_SPREAD) &&
                vibrantColor != null && vibrantSpread >= CHROMATIC_SWATCH_MIN_SPREAD
        if (shouldUseVibrant) {
            return liftDarkChromatic(checkNotNull(vibrantColor))
        }

        if (dominantLuminance < DARK_ACCENT_LUMINANCE &&
            (maxOf(dominantRed, dominantGreen, dominantBlue) <= NEAR_BLACK_MAX_CHANNEL ||
                dominantSpread <= LOW_SATURATION_CHANNEL_SPREAD)
        ) {
            return DARK_ARTWORK_NEUTRAL
        }
        return liftDarkChromatic(dominant)
    }

    fun decorativeTextColor(accentColor: Int): Int {
        val contrast = ContrastMath.contrastRatio(accentColor, DARK_WIDGET_REFERENCE)
        return if (contrast >= WHITE_ICON_MIN_CONTRAST_RATIO) accentColor else Color.WHITE
    }

    private fun liftDarkChromatic(color: Int): Int {
        val red = color ushr 16 and 0xFF
        val green = color ushr 8 and 0xFF
        val blue = color and 0xFF
        val maxChannel = maxOf(red, green, blue)
        if (weightedLuminance(red, green, blue) >= DARK_ACCENT_LUMINANCE) {
            return color or 0xFF000000.toInt()
        }

        // Scale each channel equally so dark chromatic art keeps its hue and saturation.
        val lift = DARK_CHROMATIC_TARGET_CHANNEL.toFloat() / maxChannel
        var liftedRed = (red * lift + 0.5f).toInt().coerceIn(0, 255)
        var liftedGreen = (green * lift + 0.5f).toInt().coerceIn(0, 255)
        var liftedBlue = (blue * lift + 0.5f).toInt().coerceIn(0, 255)
        val liftedLuminance = weightedLuminance(liftedRed, liftedGreen, liftedBlue)
        if (liftedLuminance > MAX_LIFTED_ARTWORK_LUMINANCE) {
            val contrastScale = (MAX_LIFTED_ARTWORK_LUMINANCE / liftedLuminance).toFloat()
            liftedRed = (liftedRed * contrastScale + 0.5f).toInt().coerceIn(0, 255)
            liftedGreen = (liftedGreen * contrastScale + 0.5f).toInt().coerceIn(0, 255)
            liftedBlue = (liftedBlue * contrastScale + 0.5f).toInt().coerceIn(0, 255)
        }
        return 0xFF000000.toInt() or
            (liftedRed shl 16) or
            (liftedGreen shl 8) or
            liftedBlue
    }

    private fun channelSpread(color: Int): Int {
        val red = color ushr 16 and 0xFF
        val green = color ushr 8 and 0xFF
        val blue = color and 0xFF
        return maxOf(red, green, blue) - minOf(red, green, blue)
    }

    private fun weightedLuminance(red: Int, green: Int, blue: Int): Double =
        0.299 * red + 0.587 * green + 0.114 * blue

    private fun darkenForWhiteForeground(color: Int): Int {
        val opaqueColor = color or 0xFF000000.toInt()
        if (ContrastMath.relativeLuminance(opaqueColor) <= MAX_WHITE_ICON_BACKGROUND_LUMINANCE) {
            return opaqueColor
        }

        // Scale RGB channels together to preserve the accent's hue while meeting 4.5:1.
        var darkestSafeScale = 0.0
        var brightestSafeScale = 1.0
        repeat(RGB_SCALE_SEARCH_ITERATIONS) {
            val scale = (darkestSafeScale + brightestSafeScale) / 2.0
            if (ContrastMath.relativeLuminance(scaleRgb(opaqueColor, scale)) <=
                MAX_WHITE_ICON_BACKGROUND_LUMINANCE
            ) {
                darkestSafeScale = scale
            } else {
                brightestSafeScale = scale
            }
        }
        return scaleRgb(opaqueColor, darkestSafeScale)
    }

    private fun scaleRgb(color: Int, scale: Double): Int {
        fun channel(shift: Int): Int =
            (((color ushr shift) and 0xFF) * scale + 0.5).toInt().coerceIn(0, 255)

        return 0xFF000000.toInt() or
            (channel(16) shl 16) or
            (channel(8) shl 8) or
            channel(0)
    }
}

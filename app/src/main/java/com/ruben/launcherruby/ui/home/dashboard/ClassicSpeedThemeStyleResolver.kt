package com.ruben.launcherruby.ui.home.dashboard

import kotlin.math.pow
import kotlin.math.roundToInt

data class ClassicSpeedThemeStyle(
    val startColor: Int,
    val endColor: Int,
    val accentColor: Int,
    val compassTextColor: Int,
)

object ClassicSpeedThemeStyleResolver {
    fun resolve(primary: Int, secondary: Int, accent: Int): ClassicSpeedThemeStyle {
        val lightTheme = relativeLuminance(primary) > LIGHT_THEME_LUMINANCE
        val needsAccentTones = lightTheme || (isNeutral(primary) && isNeutral(secondary))
        return ClassicSpeedThemeStyle(
            startColor = if (needsAccentTones) darken(accent, ACCENT_START_FACTOR) else primary,
            endColor = if (needsAccentTones) darken(accent, ACCENT_END_FACTOR) else secondary,
            accentColor = accent,
            compassTextColor = 0xFFFFFFFF.toInt(),
        )
    }

    private fun isNeutral(color: Int): Boolean {
        val red = (color shr 16) and 0xFF
        val green = (color shr 8) and 0xFF
        val blue = color and 0xFF
        return maxOf(red, green, blue) - minOf(red, green, blue) <= NEUTRAL_CHANNEL_SPREAD
    }

    private fun darken(color: Int, factor: Float): Int {
        val red = (((color shr 16) and 0xFF) * factor).roundToInt()
        val green = (((color shr 8) and 0xFF) * factor).roundToInt()
        val blue = ((color and 0xFF) * factor).roundToInt()
        return OPAQUE_ALPHA or (red shl 16) or (green shl 8) or blue
    }

    private fun relativeLuminance(color: Int): Double {
        fun channel(component: Int): Double {
            val normalized = component / 255.0
            return if (normalized <= 0.04045) {
                normalized / 12.92
            } else {
                ((normalized + 0.055) / 1.055).pow(2.4)
            }
        }
        return 0.2126 * channel((color shr 16) and 0xFF) +
            0.7152 * channel((color shr 8) and 0xFF) +
            0.0722 * channel(color and 0xFF)
    }

    private const val LIGHT_THEME_LUMINANCE = 0.55
    // Registered palettes retain >=4.5:1 through Enhanced's brightest glass tint.
    private const val ACCENT_START_FACTOR = 0.40f
    private const val ACCENT_END_FACTOR = 0.24f
    private const val NEUTRAL_CHANNEL_SPREAD = 12
    private const val OPAQUE_ALPHA = -0x1000000
}

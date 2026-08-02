package com.ruben.launcherruby.ui.home.music

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

object MusicProgressContrastResolver {
    data class Colors(val active: Int, val track: Int, val base: Int)

    fun resolve(accent: Int, background: Int): Colors = Colors(
        active = ensureContrast(accent, background),
        track = TRACK_COLOR,
        base = BASE_COLOR
    )

    fun contrastRatio(first: Int, second: Int): Double {
        val lighter = max(relativeLuminance(first), relativeLuminance(second))
        val darker = min(relativeLuminance(first), relativeLuminance(second))
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun ensureContrast(accent: Int, background: Int): Int {
        if (contrastRatio(accent, background) >= MIN_CONTRAST) return accent
        for (step in 1..BLEND_STEPS) {
            val candidate = blendWithWhite(accent, step.toFloat() / BLEND_STEPS)
            if (contrastRatio(candidate, background) >= MIN_CONTRAST) return candidate
        }
        return OPAQUE_WHITE
    }

    private fun blendWithWhite(color: Int, fraction: Float): Int {
        val inverse = 1f - fraction
        val red = (((color shr 16) and 0xFF) * inverse + 255f * fraction).toInt()
        val green = (((color shr 8) and 0xFF) * inverse + 255f * fraction).toInt()
        val blue = ((color and 0xFF) * inverse + 255f * fraction).toInt()
        return OPAQUE_ALPHA or (red shl 16) or (green shl 8) or blue
    }

    private fun relativeLuminance(color: Int): Double {
        fun channel(value: Int): Double {
            val normalized = value / 255.0
            return if (normalized <= 0.04045) {
                normalized / 12.92
            } else {
                ((normalized + 0.055) / 1.055).pow(2.4)
            }
        }
        val red = channel((color shr 16) and 0xFF)
        val green = channel((color shr 8) and 0xFF)
        val blue = channel(color and 0xFF)
        return 0.2126 * red + 0.7152 * green + 0.0722 * blue
    }

    private const val MIN_CONTRAST = 3.0
    private const val BLEND_STEPS = 20
    private const val OPAQUE_ALPHA = -0x1000000
    private const val OPAQUE_WHITE = -0x1
    private const val TRACK_COLOR = 0x5CFFFFFF
    private const val BASE_COLOR = 0x3D000000
}

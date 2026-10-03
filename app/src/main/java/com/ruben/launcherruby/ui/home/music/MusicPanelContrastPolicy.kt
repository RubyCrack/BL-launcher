package com.ruben.launcherruby.ui.home.music

/** Foregrounds for music surfaces whose brightest RGB channel is capped at 76. */
internal object MusicPanelContrastPolicy {
    const val WORST_MUSIC_SURFACE = 0xFF4C4C4C.toInt()
    const val INACTIVE_FOREGROUND = 0xFFE0E0E4.toInt()
    const val PROGRESS_TRACK = 0xFF85858D.toInt()
    private const val MIN_FOREGROUND_CONTRAST = 4.5

    /** Preserves safe accents, otherwise lifts RGB toward white only as far as necessary. */
    fun safeForeground(accent: Int): Int {
        val opaque = accent or 0xFF000000.toInt()
        if (contrastRatio(opaque, WORST_MUSIC_SURFACE) >= MIN_FOREGROUND_CONTRAST) return opaque
        var unsafeFraction = 0.0
        var safeFraction = 1.0
        repeat(24) {
            val fraction = (unsafeFraction + safeFraction) / 2.0
            if (contrastRatio(lift(opaque, fraction), WORST_MUSIC_SURFACE) >= MIN_FOREGROUND_CONTRAST) {
                safeFraction = fraction
            } else {
                unsafeFraction = fraction
            }
        }
        return lift(opaque, safeFraction)
    }

    private fun lift(color: Int, fraction: Double): Int {
        fun channel(shift: Int): Int {
            val initial = color ushr shift and 0xFF
            return (initial + (255 - initial) * fraction + 0.5).toInt()
        }
        return 0xFF000000.toInt() or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun contrastRatio(first: Int, second: Int): Double {
        val a = luminance(first)
        val b = luminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    private fun luminance(color: Int): Double =
        0.2126 * linearize(color ushr 16 and 0xFF) +
            0.7152 * linearize(color ushr 8 and 0xFF) +
            0.0722 * linearize(color and 0xFF)

    private fun linearize(channel: Int): Double {
        val value = channel / 255.0
        return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
    }
}

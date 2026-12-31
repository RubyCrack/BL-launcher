package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.theme.ContrastMath

/** Foregrounds for music surfaces whose brightest RGB channel is capped at 76. */
internal object MusicPanelContrastPolicy {
    const val MAX_SURFACE_CHANNEL = 76
    const val WORST_MUSIC_SURFACE = 0xFF4C4C4C.toInt()
    const val INACTIVE_FOREGROUND = 0xFFE0E0E4.toInt()
    const val PROGRESS_TRACK = 0xFF26262B.toInt()
    private const val MIN_FOREGROUND_CONTRAST = 4.5

    /** Preserves safe accents, otherwise lifts RGB toward white only as far as necessary. */
    fun safeForeground(accent: Int): Int {
        val opaque = accent or 0xFF000000.toInt()
        if (ContrastMath.contrastRatio(opaque, WORST_MUSIC_SURFACE) >= MIN_FOREGROUND_CONTRAST) return opaque
        var unsafeFraction = 0.0
        var safeFraction = 1.0
        repeat(24) {
            val fraction = (unsafeFraction + safeFraction) / 2.0
            if (ContrastMath.contrastRatio(lift(opaque, fraction), WORST_MUSIC_SURFACE) >= MIN_FOREGROUND_CONTRAST) {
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
}

package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPanelContrastPolicyTest {
    @Test
    fun allThemeAccentsAndExtremeArtworkRemainReadableAgainstBrightestMusicSurface() {
        val accents = intArrayOf(
            0xFF2962FF.toInt(), 0xFFFF3366.toInt(), 0xFF00E5FF.toInt(),
            0xFFFF2A75.toInt(), 0xFF33B5E5.toInt(), 0xFF00E676.toInt(),
            0xFFFFAB00.toInt(), 0xFFFF3B30.toInt(), 0xFFAF52DE.toInt(),
            0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF444444.toInt(),
            0xFF0000FF.toInt(), 0xFFFF0000.toInt(), 0x22001122
        )
        for (accent in accents) {
            val foreground = MusicPanelContrastPolicy.safeForeground(accent)
            assertEquals(255, foreground ushr 24)
            assertTrue("contrast for ${accent.toUInt().toString(16)}", contrast(foreground) >= 4.5)
            for (shift in intArrayOf(0, 8, 16)) {
                assertTrue((foreground ushr shift and 255) >= (accent ushr shift and 255))
            }
            assertEquals(foreground, MusicPanelContrastPolicy.safeForeground(foreground))
        }
    }

    @Test
    fun safeAccentRemainsExactAndTranslucentInputBecomesOpaque() {
        assertEquals(0xFF00E5FF.toInt(), MusicPanelContrastPolicy.safeForeground(0xFF00E5FF.toInt()))
        assertEquals(0xFFFFFFFF.toInt(), MusicPanelContrastPolicy.safeForeground(0x33FFFFFF))
    }

    @Test
    fun inactiveModesAndProgressTrackHaveStableContrastWithoutTransparency() {
        assertTrue(contrast(MusicPanelContrastPolicy.INACTIVE_FOREGROUND) >= 4.5)
        for (accent in intArrayOf(0xFF00E5FF.toInt(), 0xFF00E676.toInt(), 0xFFFFAB00.toInt(), -1)) {
            val fill = MusicPanelContrastPolicy.safeForeground(accent)
            assertTrue(com.ruben.launcherruby.core.theme.ContrastMath.contrastRatio(
                fill, MusicPanelContrastPolicy.PROGRESS_TRACK
            ) >= 3.0)
        }
        assertEquals(255, MusicPanelContrastPolicy.PROGRESS_TRACK ushr 24)
    }

    private fun contrast(color: Int): Double =
        (luminance(color) + 0.05) / (luminance(MusicPanelContrastPolicy.WORST_MUSIC_SURFACE) + 0.05)

    private fun luminance(color: Int): Double {
        fun linear(shift: Int): Double {
            val encoded = (color ushr shift and 255) / 255.0
            return if (encoded <= 0.04045) encoded / 12.92 else Math.pow((encoded + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }
}

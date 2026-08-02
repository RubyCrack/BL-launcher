package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicProgressContrastResolverTest {
    @Test
    fun readableAccentIsPreserved() {
        val colors = MusicProgressContrastResolver.resolve(
            accent = 0xFFFF4081.toInt(),
            background = 0xFF183247.toInt()
        )

        assertEquals(0xFFFF4081.toInt(), colors.active)
    }

    @Test
    fun similarAccentIsLightenedUntilItReachesThreeToOne() {
        val background = 0xFF214B68.toInt()
        val colors = MusicProgressContrastResolver.resolve(
            accent = 0xFF285B78.toInt(),
            background = background
        )

        assertTrue(colors.active != 0xFF285B78.toInt())
        assertTrue(MusicProgressContrastResolver.contrastRatio(colors.active, background) >= 3.0)
    }

    @Test
    fun trackAndBaseUseStableDualLayerAlphas() {
        val colors = MusicProgressContrastResolver.resolve(0xFFFFFFFF.toInt(), 0xFF111111.toInt())

        assertEquals(0x5CFFFFFF, colors.track)
        assertEquals(0x3D000000, colors.base)
    }
}

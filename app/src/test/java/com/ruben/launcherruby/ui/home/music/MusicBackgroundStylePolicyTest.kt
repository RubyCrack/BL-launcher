package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.prefs.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicBackgroundStylePolicyTest {
    @Test fun staticPalettePreservesOtherStylesAndDisablesArtworkAndCanvas() {
        assertEquals(MusicBackgroundStylePolicy.PALETTE, MusicBackgroundStylePolicy.normalize("PALETTE"))
        assertTrue(MusicBackgroundStylePolicy.isStaticPaletteEnabled(Prefs.BG_MODE_MUSIC, "palette"))
        assertFalse(MusicBackgroundStylePolicy.isStaticPaletteEnabled(Prefs.BG_MODE_THEME, "palette"))
        assertFalse(MusicBackgroundStylePolicy.isArtworkEnabled(Prefs.BG_MODE_MUSIC, "palette", true))
        assertFalse(MusicBackgroundStylePolicy.areCanvasControlsEnabled(Prefs.BG_MODE_MUSIC, "palette", true))
        assertEquals("artwork", MusicBackgroundStylePolicy.normalize("artwork"))
        assertEquals("gradient", MusicBackgroundStylePolicy.normalize("gradient"))
    }


    @Test
    fun unknownStyleNormalizesToGradient() {
        assertEquals("gradient", MusicBackgroundStylePolicy.normalize("legacy"))
    }

    @Test
    fun artworkRequiresMusicModeAndBackdropView() {
        assertTrue(MusicBackgroundStylePolicy.isArtworkEnabled(Prefs.BG_MODE_MUSIC, "artwork", true))
        assertFalse(MusicBackgroundStylePolicy.isArtworkEnabled(Prefs.BG_MODE_THEME, "artwork", true))
        assertFalse(MusicBackgroundStylePolicy.isArtworkEnabled(Prefs.BG_MODE_MUSIC, "artwork", false))
    }

    @Test
    fun artworkDisablesCanvasWithoutDeletingItsStoredChoice() {
        assertFalse(MusicBackgroundStylePolicy.areCanvasControlsEnabled(Prefs.BG_MODE_MUSIC, "artwork", true))
        assertTrue(MusicBackgroundStylePolicy.areCanvasControlsEnabled(Prefs.BG_MODE_MUSIC, "gradient", true))
    }

    @Test
    fun storedCanvasChoiceSurvivesModeAndStyleTransitions() {
        val storedCanvas = true

        assertFalse(
            MusicBackgroundStylePolicy.areCanvasControlsEnabled(
                Prefs.BG_MODE_THEME,
                MusicBackgroundStylePolicy.GRADIENT,
                storedCanvas
            )
        )
        assertFalse(
            MusicBackgroundStylePolicy.areCanvasControlsEnabled(
                Prefs.BG_MODE_MUSIC,
                MusicBackgroundStylePolicy.ARTWORK,
                storedCanvas
            )
        )
        assertTrue(
            MusicBackgroundStylePolicy.areCanvasControlsEnabled(
                Prefs.BG_MODE_MUSIC,
                MusicBackgroundStylePolicy.GRADIENT,
                storedCanvas
            )
        )
        assertTrue(storedCanvas)
    }
}

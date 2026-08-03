package com.ruben.launcherruby.ui.home.dashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassicSpeedThemeStyleResolverTest {
    @Test
    fun coloredDarkThemeKeepsItsPrimaryAndSecondaryColors() {
        val style = ClassicSpeedThemeStyleResolver.resolve(
            primary = 0xFF2A0A18.toInt(),
            secondary = 0xFF1A050F.toInt(),
            accent = 0xFFFF2A75.toInt()
        )

        assertEquals(0xFF2A0A18.toInt(), style.startColor)
        assertEquals(0xFF1A050F.toInt(), style.endColor)
        assertEquals(0xFFFF2A75.toInt(), style.accentColor)
    }

    @Test
    fun neutralDarkThemeDerivesVisibleDarkTonesFromAccent() {
        val primary = 0xFF0A0A0A.toInt()
        val secondary = 0xFF000000.toInt()
        val style = ClassicSpeedThemeStyleResolver.resolve(
            primary = primary,
            secondary = secondary,
            accent = 0xFFFF3366.toInt()
        )

        assertNotEquals(primary, style.startColor)
        assertNotEquals(secondary, style.endColor)
        assertTrue(((style.startColor shr 16) and 0xFF) > ((style.startColor shr 8) and 0xFF))
        assertTrue(relativeLuminance(style.startColor) < 0.35)
        assertTrue(relativeLuminance(style.endColor) < 0.20)
    }

    @Test
    fun lightThemeProducesDistinctDarkAccentTones() {
        val primary = 0xFFE0E5EC.toInt()
        val secondary = 0xFFFFFFFF.toInt()
        val style = ClassicSpeedThemeStyleResolver.resolve(
            primary = primary,
            secondary = secondary,
            accent = 0xFF2962FF.toInt()
        )

        assertNotEquals(primary, style.startColor)
        assertNotEquals(secondary, style.endColor)
        assertNotEquals(style.startColor, style.endColor)
        assertTrue(relativeLuminance(style.startColor) < 0.35)
        assertTrue(relativeLuminance(style.endColor) < 0.20)
        assertEquals(0xFF2962FF.toInt(), style.accentColor)
    }

    private fun relativeLuminance(color: Int): Double {
        fun channel(component: Int): Double {
            val normalized = component / 255.0
            return if (normalized <= 0.04045) {
                normalized / 12.92
            } else {
                Math.pow((normalized + 0.055) / 1.055, 2.4)
            }
        }
        return 0.2126 * channel((color shr 16) and 0xFF) +
            0.7152 * channel((color shr 8) and 0xFF) +
            0.0722 * channel(color and 0xFF)
    }
}

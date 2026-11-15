package com.ruben.launcherruby.core.theme

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ThemeManagerContractTest {

    @Test
    fun registersSportRedAndCyberPurpleThemes() {
        val sportRed = ThemeManager.getThemeColors("Sport Red")
        assertEquals(0xFF240808.toInt(), sportRed.primary)
        assertEquals(0xFF120303.toInt(), sportRed.secondary)
        assertEquals(0xFFFF3B30.toInt(), sportRed.accent)

        val cyberPurple = ThemeManager.getThemeColors("Cyber Purple")
        assertEquals(0xFF1A0C2E.toInt(), cyberPurple.primary)
        assertEquals(0xFF0E051B.toInt(), cyberPurple.secondary)
        assertEquals(0xFFAF52DE.toInt(), cyberPurple.accent)
    }

    @Test
    fun allExpectedThemesArePresent() {
        val expected = setOf(
            "Light",
            "Dark",
            "Sky Glass",
            "Rose Dusk",
            "Arctic Drive",
            "Emerald Night",
            "Midnight Drive",
            "Sport Red",
            "Cyber Purple"
        )
        assertTrue(ThemeManager.themeNames.containsAll(expected))
    }
}

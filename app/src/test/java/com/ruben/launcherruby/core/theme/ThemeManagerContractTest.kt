package com.ruben.launcherruby.core.theme

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeManagerContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/core/theme/ThemeManager.kt"
    ).readText()

    @Test
    fun registersSportRedAndCyberPurpleThemes() {
        assertTrue(source.contains("\"Sport Red\"      to ThemeColors(0xFF240808.toInt(), 0xFF120303.toInt(), 0xFFFF3B30.toInt())"))
        assertTrue(source.contains("\"Cyber Purple\"   to ThemeColors(0xFF1A0C2E.toInt(), 0xFF0E051B.toInt(), 0xFFAF52DE.toInt())"))
    }

    @Test
    fun allExpectedThemesArePresent() {
        listOf(
            "\"Light\"",
            "\"Dark\"",
            "\"Sky Glass\"",
            "\"Rose Dusk\"",
            "\"Arctic Drive\"",
            "\"Emerald Night\"",
            "\"Midnight Drive\"",
            "\"Sport Red\"",
            "\"Cyber Purple\""
        ).forEach { themeToken ->
            assertTrue("Expected theme token $themeToken in ThemeManager", source.contains(themeToken))
        }
    }
}

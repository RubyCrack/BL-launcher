package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsPalettePolicyTest {

    @Test
    fun `light theme uses restrained opaque surfaces`() {
        val palette = SettingsPalettePolicy.forTheme("Light")
        assertNotNull(palette)
        palette!!

        val colors = listOf(
            palette.backgroundPrimary,
            palette.backgroundSecondary,
            palette.cardSurface,
            palette.controlSurface,
            palette.selectedSurface,
            palette.sidebarSurface,
            palette.sidebarSelection
        )

        colors.forEach { color ->
            assertEquals(0xFF, color ushr 24)
            assertNotEquals(0xFFFFFFFF.toInt(), color)
            assertNotEquals(0xFF000000.toInt(), color)
        }
        assertNotEquals(palette.backgroundPrimary, palette.cardSurface)
        assertNotEquals(palette.cardSurface, palette.selectedSurface)
    }

    @Test
    fun `dark and colored themes retain their existing palette`() {
        assertNull(SettingsPalettePolicy.forTheme("Dark"))
        assertNull(SettingsPalettePolicy.forTheme("Sky Glass"))
        assertNull(SettingsPalettePolicy.forTheme(null))
    }

    @Test
    fun `light segmented labels remain opaque and readable in both states`() {
        val palette = SettingsPalettePolicy.forTheme("Light")!!

        val selected = SettingsPalettePolicy.segmentOptionStyle("Light", selected = true)
        val inactive = SettingsPalettePolicy.segmentOptionStyle("Light", selected = false)

        assertEquals(palette.textPrimary, selected.textColor)
        assertEquals(palette.textSecondary, inactive.textColor)
        assertEquals(1f, selected.alpha)
        assertEquals(1f, inactive.alpha)
    }

    @Test
    fun `dark segmented labels retain distinct opaque colors`() {
        val selected = SettingsPalettePolicy.segmentOptionStyle("Dark", selected = true)
        val inactive = SettingsPalettePolicy.segmentOptionStyle("Dark", selected = false)

        assertEquals(0xFF000000.toInt(), selected.textColor)
        assertEquals(0xBBFFFFFF.toInt(), inactive.textColor)
        assertEquals(1f, selected.alpha)
        assertEquals(1f, inactive.alpha)
    }
}

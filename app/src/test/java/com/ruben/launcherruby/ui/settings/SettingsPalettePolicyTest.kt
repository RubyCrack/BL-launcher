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
    fun `light palette preserves every current styling color`() {
        val palette = SettingsPalettePolicy.forTheme("Light")!!

        assertEquals(0xFFD0D7E0.toInt(), palette.backgroundPrimary)
        assertEquals(0xFFBEC8D3.toInt(), palette.backgroundSecondary)
        assertEquals(0xFFD9E0E8.toInt(), palette.cardSurface)
        assertEquals(0xFFAAB5C2.toInt(), palette.cardStroke)
        assertEquals(0xFFC8D1DC.toInt(), palette.controlSurface)
        assertEquals(0xFFB4C0CD.toInt(), palette.selectedSurface)
        assertEquals(0xFF30323B.toInt(), palette.sidebarSurface)
        assertEquals(0xFF565963.toInt(), palette.sidebarSelection)
        assertEquals(0xFF454852.toInt(), palette.backSurface)
        assertEquals(0xFF252936.toInt(), palette.textPrimary)
        assertEquals(0xFF626978.toInt(), palette.textSecondary)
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

    @Test
    fun `all non light themes preserve the dark fallback contract`() {
        listOf("Dark", "Sky Glass", "Rose Dusk", "Arctic Drive", "Emerald Night", "Midnight Drive", null)
            .forEach { theme -> assertNull(SettingsPalettePolicy.forTheme(theme)) }

        val selected = SettingsPalettePolicy.segmentOptionStyle("Midnight Drive", selected = true)
        val inactive = SettingsPalettePolicy.segmentOptionStyle("Midnight Drive", selected = false)
        assertEquals(0xFF000000.toInt(), selected.textColor)
        assertEquals(0xBBFFFFFF.toInt(), inactive.textColor)
        assertEquals(1f, selected.alpha)
        assertEquals(1f, inactive.alpha)
    }
}

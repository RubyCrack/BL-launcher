package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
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
        assertEquals(0xFF4F5664.toInt(), palette.textSecondary)
    }

    @Test
    fun `permission status colors cover light and dark states`() {
        assertEquals(
            0xFF245F50.toInt(),
            SettingsPalettePolicy.permissionStatusColor("Light", granted = true)
        )
        assertEquals(
            0xFF9B1C16.toInt(),
            SettingsPalettePolicy.permissionStatusColor("Light", granted = false)
        )
        assertEquals(
            0xFF9DD9BE.toInt(),
            SettingsPalettePolicy.permissionStatusColor("Dark", granted = true)
        )
        assertEquals(
            0xFFF27171.toInt(),
            SettingsPalettePolicy.permissionStatusColor("Dark", granted = false)
        )
    }

    @Test
    fun `permission status colors preserve the dark fallback`() {
        listOf("Sky Glass", "Rose Dusk", "Arctic Drive", "Emerald Night", "Midnight Drive", "Sport Red", "Cyber Purple", null)
            .forEach { theme ->
                assertEquals(
                    0xFF9DD9BE.toInt(),
                    SettingsPalettePolicy.permissionStatusColor(theme, granted = true)
                )
                assertEquals(
                    0xFFF27171.toInt(),
                    SettingsPalettePolicy.permissionStatusColor(theme, granted = false)
                )
            }
    }

    @Test
    fun `permission status background masks foreground alpha per theme`() {
        assertEquals(
            0x18245F50,
            SettingsPalettePolicy.permissionStatusBackgroundColor("Light", 0xFF245F50.toInt())
        )
        assertEquals(
            0x209DD9BE,
            SettingsPalettePolicy.permissionStatusBackgroundColor("Dark", 0xFF9DD9BE.toInt())
        )
        assertEquals(
            0x20F27171,
            SettingsPalettePolicy.permissionStatusBackgroundColor(null, 0xFFF27171.toInt())
        )
    }

    @Test
    fun `danger color uses light danger only for light theme`() {
        assertEquals(0xFFB3261E.toInt(), SettingsPalettePolicy.dangerColor("Light"))
        assertEquals(0xFFE35A5A.toInt(), SettingsPalettePolicy.dangerColor("Dark"))
        assertEquals(0xFFE35A5A.toInt(), SettingsPalettePolicy.dangerColor("Sky Glass"))
        assertEquals(0xFFE35A5A.toInt(), SettingsPalettePolicy.dangerColor(null))
    }

    @Test
    fun `permission status tags stay stable for live theme recoloring`() {
        assertEquals("settings_permission_granted", SETTINGS_PERMISSION_GRANTED_TAG)
        assertEquals("settings_permission_pending", SETTINGS_PERMISSION_PENDING_TAG)
    }

    @Test
    fun `pressed feedback color uses light and dark fallbacks`() {
        assertEquals(
            0x1A252936,
            SettingsPalettePolicy.pressedFeedbackColor("Light")
        )
        listOf("Dark", "Sky Glass", null).forEach { theme ->
            assertEquals(
                0x1FFFFFFF,
                SettingsPalettePolicy.pressedFeedbackColor(theme)
            )
        }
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
        listOf("Dark", "Sky Glass", "Rose Dusk", "Arctic Drive", "Emerald Night", "Midnight Drive", "Sport Red", "Cyber Purple", null)
            .forEach { theme -> assertNull(SettingsPalettePolicy.forTheme(theme)) }

        val selected = SettingsPalettePolicy.segmentOptionStyle("Midnight Drive", selected = true)
        val inactive = SettingsPalettePolicy.segmentOptionStyle("Midnight Drive", selected = false)
        assertEquals(0xFF000000.toInt(), selected.textColor)
        assertEquals(0xBBFFFFFF.toInt(), inactive.textColor)
        assertEquals(1f, selected.alpha)
        assertEquals(1f, inactive.alpha)
    }

    @Test
    fun `dark chrome produces opaque theme-tinted surfaces across dark themes`() {
        val dark = SettingsPalettePolicy.darkChrome("Dark")
        val sky = SettingsPalettePolicy.darkChrome("Sky Glass")
        val emerald = SettingsPalettePolicy.darkChrome("Emerald Night")

        listOf(dark, sky, emerald).forEach { chrome ->
            assertEquals(0xFF, chrome.sidebarSurface ushr 24)
            assertEquals(0xFF, chrome.cardSurface ushr 24)
            assertEquals(0xFF, chrome.controlSurface ushr 24)
            assertEquals(0xFF, chrome.accentStroke ushr 24)
        }
        assertNotEquals(dark.cardSurface, sky.cardSurface)
        assertNotEquals(sky.cardSurface, emerald.cardSurface)
        assertNotEquals(dark.accentStroke, sky.accentStroke)
    }
}

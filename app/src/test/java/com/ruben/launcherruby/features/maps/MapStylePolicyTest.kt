package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.R
import org.junit.Assert.assertEquals
import org.junit.Test

class MapStylePolicyTest {

    @Test
    fun autoStyleUsesLightByDayAndDarkOrColoredThemeByNight() {
        assertEquals(R.raw.map_style_light, MapSurfaceController.resolveStyleResId("auto", false, "Dark"))
        assertEquals(R.raw.map_style_light, MapSurfaceController.resolveStyleResId("auto", false, "Rose Dusk"))
        assertEquals(R.raw.map_style_light, MapSurfaceController.resolveStyleResId("auto", false, "Light"))

        assertEquals(R.raw.map_style_dark, MapSurfaceController.resolveStyleResId("auto", true, "Dark"))
        assertEquals(R.raw.map_style_rose_dusk, MapSurfaceController.resolveStyleResId("auto", true, "Rose Dusk"))
        assertEquals(R.raw.map_style_dark, MapSurfaceController.resolveStyleResId("auto", true, "Light"))
    }

    @Test
    fun themeStyleFollowsLauncherThemeRegardlessOfNightMode() {
        for (night in listOf(false, true)) {
            assertEquals(R.raw.map_style_light, MapSurfaceController.resolveStyleResId("theme", night, "Light"))
            assertEquals(R.raw.map_style_dark, MapSurfaceController.resolveStyleResId("theme", night, "Dark"))
            assertEquals(R.raw.map_style_rose_dusk, MapSurfaceController.resolveStyleResId("theme", night, "Rose Dusk"))
        }
    }

    @Test
    fun explicitStylesIgnoreThemeAndNightSchedule() {
        for (night in listOf(false, true)) {
            for (theme in listOf("Light", "Dark", "Rose Dusk")) {
                assertEquals(R.raw.map_style_light, MapSurfaceController.resolveStyleResId("light", night, theme))
                assertEquals(R.raw.map_style_dark, MapSurfaceController.resolveStyleResId("dark", night, theme))
                assertEquals(R.raw.map_style_racing, MapSurfaceController.resolveStyleResId("racing", night, theme))
            }
        }
    }

    @Test
    fun carFollowsTheResolvedMapStyle() {
        val modelsByTheme = mapOf(
            "Dark" to R.drawable.ic_c4,
            "Light" to R.drawable.ic_c4_white_solid,
            "Arctic Drive" to R.drawable.ic_c4_arctic_drive,
            "Sky Glass" to R.drawable.ic_c4_sky_glass,
            "Midnight Drive" to R.drawable.ic_c4_midnight_drive,
            "Cyber Purple" to R.drawable.ic_c4_cyber_purple,
            "Emerald Night" to R.drawable.ic_c4_emerald_night,
            "Rose Dusk" to R.drawable.ic_c4_rose_dusk,
            "Sport Red" to R.drawable.ic_c4_sport_red
        )
        for ((theme, model) in modelsByTheme) {
            val style = MapSurfaceController.resolveStyleResId("theme", false, theme)
            assertEquals(theme, model, MapSurfaceController.carIconForStyle(style))
        }
        val daylight = MapSurfaceController.resolveStyleResId("auto", false, "Midnight Drive")
        assertEquals(R.drawable.ic_c4_white_solid, MapSurfaceController.carIconForStyle(daylight))
        assertEquals(R.drawable.ic_c4_white_panoramic, MapSurfaceController.carIconForStyle(R.raw.map_style_racing))
    }
}

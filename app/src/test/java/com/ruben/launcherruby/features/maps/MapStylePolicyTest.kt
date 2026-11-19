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
}

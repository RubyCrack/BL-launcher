package com.ruben.launcherruby.core.prefs

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class DashboardStyleTest {

    @Test
    fun resolvesMinimalPrecedencePerDashboardAndNormalizesInvalidQuality() {
        val prefs = ProfilePrefsManager(RuntimeEnvironment.getApplication())
        prefs.putString(Prefs.Key.GRAPHICS_QUALITY, "enhanced")
        prefs.putBoolean(Prefs.Key.CLASSIC_MINIMAL, true)
        prefs.putBoolean(Prefs.Key.CARD_MINIMAL, false)
        prefs.putBoolean(Prefs.Key.PERFORMANCE_MINIMAL, false)

        assertEquals("minimal", prefs.dashboardStyle("classic"))
        assertEquals("enhanced", prefs.dashboardStyle("card"))
        assertEquals("enhanced", prefs.dashboardStyle("performance"))
        assertEquals("enhanced", prefs.dashboardStyle("unknown"))

        prefs.putString(Prefs.Key.GRAPHICS_QUALITY, "legacy_unknown_value")
        assertEquals("minimal", prefs.dashboardStyle("classic"))
        assertEquals("standard", prefs.dashboardStyle("card"))
        assertEquals("standard", prefs.dashboardStyle("performance"))
    }
}

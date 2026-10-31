package com.ruben.launcherruby.ui.settings

import android.app.Application
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.activities.HomeActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class LauncherBrightnessRegressionTest {
    @Test fun homeResumeRestoresManualBrightnessAndCanReturnToSystemBrightness() {
        // The detached Home takes its normal early return, without starting map or OEM clients.
        val fixture = Robolectric.buildActivity(HomeActivity::class.java).create()
        val home = fixture.get()
        val profiles = ProfilePrefsManager(home)
        val resume = HomeActivity::class.java.getDeclaredMethod("onResume").apply { isAccessible = true }
        try {
            profiles.putString(Prefs.Key.BRILLO_MODO, "manual")
            for ((stored, expected) in listOf(20 to .2f, -50 to .1f, 200 to 1f)) {
                profiles.putInt(Prefs.Key.BRILLO_VALOR, stored)
                resume.invoke(home)
                assertEquals(expected, home.window.attributes.screenBrightness, .001f)
            }
            profiles.putString(Prefs.Key.BRILLO_MODO, "auto")
            resume.invoke(home)
            assertEquals(-1f, home.window.attributes.screenBrightness, .001f)
        } finally { fixture.destroy() }
    }
}

package com.ruben.launcherruby.features.spotify.auth

import android.content.Intent
import com.ruben.launcherruby.ui.activities.SettingsActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class SpotifyReturnActivityTest {
    @Test fun returnReusesSettingsWithoutPassingExternalExtrasOrClearingConsent() {
        val activity = Robolectric.buildActivity(SpotifyReturnActivity::class.java,
            Intent().putExtra("code", "untrusted").putExtra("settings_section", "admin")).create().get()
        val next = shadowOf(activity).nextStartedActivity
        assertEquals(SettingsActivity::class.java.name, next.component!!.className)
        assertTrue(next.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT != 0)
        assertEquals(0, next.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP)
        assertFalse(next.hasExtra("code"))
        assertEquals("music", next.getStringExtra("settings_tab"))
        assertTrue(activity.isFinishing)
    }
}

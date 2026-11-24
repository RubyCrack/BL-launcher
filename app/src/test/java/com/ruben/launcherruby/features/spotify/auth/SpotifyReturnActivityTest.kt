package com.ruben.launcherruby.features.spotify.auth

import android.content.Intent
import android.net.Uri
import com.ruben.launcherruby.ui.activities.SettingsActivity
import org.junit.After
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
    @After fun tearDown() {
        SpotifyReturnActivity.clearPendingReturn()
    }

    @Test fun returnReusesSettingsWithoutPassingExternalExtrasOrClearingConsent() {
        SpotifyReturnActivity.armPendingReturn()
        val activity = Robolectric.buildActivity(SpotifyReturnActivity::class.java,
            Intent().putExtra("code", "untrusted").putExtra("settings_section", "admin")).create().get()
        val next = shadowOf(activity).nextStartedActivity
        assertNotNull(next)
        assertEquals(SettingsActivity::class.java.name, next!!.component!!.className)
        assertTrue(next.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT != 0)
        assertEquals(0, next.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP)
        assertFalse(next.hasExtra("code"))
        assertEquals("music", next.getStringExtra("settings_tab"))
        assertTrue(activity.isFinishing)

        // Pending return is one-shot; a subsequent unsolicited launch must not reopen Settings.
        val replay = Robolectric.buildActivity(SpotifyReturnActivity::class.java,
            Intent(Intent.ACTION_VIEW, Uri.parse("launcherruby://spotify-return"))).create().get()
        assertNull(shadowOf(replay).nextStartedActivity)
        assertTrue(replay.isFinishing)
    }

    @Test fun unsolicitedLaunchFinishesSilentlyWithoutLaunchingSettings() {
        val activity = Robolectric.buildActivity(SpotifyReturnActivity::class.java,
            Intent(Intent.ACTION_VIEW, Uri.parse("launcherruby://spotify-return"))
                .putExtra("settings_section", "admin")).create().get()
        assertNull(shadowOf(activity).nextStartedActivity)
        assertTrue(activity.isFinishing)
    }
}

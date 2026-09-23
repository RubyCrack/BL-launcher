package com.ruben.launcherruby.features.music.policy

import android.media.session.PlaybackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundMusicResumePolicyTest {
    @Test
    fun playIsRequestedOnlyWhenSessionAdvertisesIt() {
        assertFalse(BackgroundMusicResumePolicy.allowsPlayAction(0L))
        assertTrue(BackgroundMusicResumePolicy.allowsPlayAction(PlaybackState.ACTION_PLAY))
        assertTrue(BackgroundMusicResumePolicy.allowsPlayAction(PlaybackState.ACTION_PLAY_PAUSE))
        assertFalse(BackgroundMusicResumePolicy.allowsPlayAction(PlaybackState.ACTION_SKIP_TO_NEXT))
    }

    @Test
    fun confirmedPlaybackNeedsNoVisualLaunch() {
        assertEquals(
            BackgroundMusicResumePolicy.Decision.CONFIRMED,
            BackgroundMusicResumePolicy.decideAfterDelay(
                hostAvailable = true,
                homeForeground = true,
                settingsForeground = false,
                playbackActive = true
            )
        )
    }

    @Test
    fun ignoredPlayMayOpenAppOnlyWhileHomeStillHasFocus() {
        assertEquals(
            BackgroundMusicResumePolicy.Decision.OPEN_APP,
            BackgroundMusicResumePolicy.decideAfterDelay(true, true, false, false)
        )
        assertEquals(
            BackgroundMusicResumePolicy.Decision.SKIP,
            BackgroundMusicResumePolicy.decideAfterDelay(true, false, false, false)
        )
        assertEquals(
            BackgroundMusicResumePolicy.Decision.SKIP,
            BackgroundMusicResumePolicy.decideAfterDelay(true, true, true, false)
        )
        assertEquals(
            BackgroundMusicResumePolicy.Decision.SKIP,
            BackgroundMusicResumePolicy.decideAfterDelay(false, true, false, false)
        )
    }
}

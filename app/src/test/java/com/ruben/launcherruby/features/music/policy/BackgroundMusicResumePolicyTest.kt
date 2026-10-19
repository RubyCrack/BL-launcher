package com.ruben.launcherruby.features.music.policy

import android.media.session.PlaybackState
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
}

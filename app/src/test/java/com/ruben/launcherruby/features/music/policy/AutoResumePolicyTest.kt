package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoResumePolicyTest {

    @Test fun disabled_neverResumes() {
        assertFalse(
            AutoResumePolicy.shouldResume(
                autoResumeEnabled = false,
                launchRequested = true,
                packageName = "com.spotify.music",
                isPlayingOrBuffering = false,
                isNativeRadio = false
            )
        )
    }

    @Test fun preferredPausedMusicSession_resumes() {
        assertTrue(
            AutoResumePolicy.shouldResume(
                autoResumeEnabled = true,
                launchRequested = true,
                packageName = "com.spotify.music",
                isPlayingOrBuffering = false,
                isNativeRadio = false
            )
        )
    }

    @Test fun alreadyPlayingSession_doesNotResumeAgain() {
        assertFalse(
            AutoResumePolicy.shouldResume(
                autoResumeEnabled = true,
                launchRequested = true,
                packageName = "com.spotify.music",
                isPlayingOrBuffering = true,
                isNativeRadio = false
            )
        )
    }

    @Test fun autoLaunchedNonPreferredSession_resumes() {
        assertTrue(
            AutoResumePolicy.shouldResume(
                autoResumeEnabled = true,
                launchRequested = true,
                packageName = "deezer.android.app",
                isPlayingOrBuffering = false,
                isNativeRadio = false
            )
        )
    }

    @Test fun nativeRadioSession_doesNotUseMusicAutoResume() {
        assertFalse(
            AutoResumePolicy.shouldResume(
                autoResumeEnabled = true,
                launchRequested = true,
                packageName = "com.jancar.radio",
                isPlayingOrBuffering = false,
                isNativeRadio = true
            )
        )
    }

    @Test fun pausedPreferredSessionWithoutLauncherRequest_doesNotResume() {
        assertFalse(
            AutoResumePolicy.shouldResume(
                autoResumeEnabled = true,
                launchRequested = false,
                packageName = "com.spotify.music",
                isPlayingOrBuffering = false,
                isNativeRadio = false
            )
        )
    }

    @Test fun pendingLaunchForAlreadyActiveSession_isCleared() {
        assertTrue(
            AutoResumePolicy.shouldClearLaunchRequest(
                launchRequested = true,
                isPlayingOrBuffering = true
            )
        )
    }

    @Test fun pendingLaunchForPausedSession_isKeptForResume() {
        assertFalse(
            AutoResumePolicy.shouldClearLaunchRequest(
                launchRequested = true,
                isPlayingOrBuffering = false
            )
        )
    }
}

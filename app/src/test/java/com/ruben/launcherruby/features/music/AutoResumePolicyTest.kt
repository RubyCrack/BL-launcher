package com.ruben.launcherruby.features.music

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
                preferredPackage = "com.spotify.music",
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
                preferredPackage = "com.spotify.music",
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
                preferredPackage = "com.spotify.music",
                isPlayingOrBuffering = true,
                isNativeRadio = false
            )
        )
    }

    @Test fun nonPreferredSession_doesNotStealPlayback() {
        assertFalse(
            AutoResumePolicy.shouldResume(
                autoResumeEnabled = true,
                launchRequested = true,
                packageName = "deezer.android.app",
                preferredPackage = "com.spotify.music",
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
                preferredPackage = "com.jancar.radio",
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
                preferredPackage = "com.spotify.music",
                isPlayingOrBuffering = false,
                isNativeRadio = false
            )
        )
    }
}

package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertEquals
import org.junit.Test

class SmartMusicLaunchPolicyTest {

    @Test
    fun alreadyPlayingReturnsDoNothing() {
        val decision = SmartMusicLaunchPolicy.evaluate(
            targetPackage = "com.spotify.music",
            isAudioActive = true,
            isStatePlaying = true,
            activePackage = "com.spotify.music",
            hasActiveController = true,
            isControllerPlaying = true,
            isNativeRadio = false
        )
        assertEquals(SmartLaunchDecision.ALREADY_PLAYING_DO_NOTHING, decision)
    }

    @Test
    fun activeControllerPausedReturnsResumeInBackground() {
        val decision = SmartMusicLaunchPolicy.evaluate(
            targetPackage = "com.spotify.music",
            isAudioActive = false,
            isStatePlaying = false,
            activePackage = "com.spotify.music",
            hasActiveController = true,
            isControllerPlaying = false,
            isNativeRadio = false
        )
        assertEquals(SmartLaunchDecision.RESUME_IN_BACKGROUND, decision)
    }

    @Test
    fun deadProcessWithoutControllerReturnsLaunchActivityNeeded() {
        val decision = SmartMusicLaunchPolicy.evaluate(
            targetPackage = "com.spotify.music",
            isAudioActive = false,
            isStatePlaying = false,
            activePackage = null,
            hasActiveController = false,
            isControllerPlaying = false,
            isNativeRadio = false
        )
        assertEquals(SmartLaunchDecision.LAUNCH_ACTIVITY_NEEDED, decision)
    }

    @Test
    fun audioActiveWithDifferentOrNullPackageReturnsDoNothing() {
        val decision = SmartMusicLaunchPolicy.evaluate(
            targetPackage = "com.spotify.music",
            isAudioActive = true,
            isStatePlaying = false,
            activePackage = null,
            hasActiveController = false,
            isControllerPlaying = false,
            isNativeRadio = false
        )
        assertEquals(SmartLaunchDecision.ALREADY_PLAYING_DO_NOTHING, decision)
    }

    @Test
    fun audioActiveWithDifferentConcretePackageReturnsLaunchNeeded() {
        val decision = SmartMusicLaunchPolicy.evaluate(
            targetPackage = "com.spotify.music",
            isAudioActive = true,
            isStatePlaying = false,
            activePackage = "com.google.android.apps.youtube.music",
            hasActiveController = false,
            isControllerPlaying = false,
            isNativeRadio = false
        )
        assertEquals(SmartLaunchDecision.LAUNCH_ACTIVITY_NEEDED, decision)
    }

    @Test
    fun nativeRadioAlwaysReturnsLaunchActivityNeeded() {
        val decision = SmartMusicLaunchPolicy.evaluate(
            targetPackage = "com.jancar.radio",
            isAudioActive = false,
            isStatePlaying = false,
            activePackage = null,
            hasActiveController = false,
            isControllerPlaying = false,
            isNativeRadio = true
        )
        assertEquals(SmartLaunchDecision.LAUNCH_ACTIVITY_NEEDED, decision)
    }
}

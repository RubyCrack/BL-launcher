package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.features.music.MusicManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAlbumGlowControllerTest {

    @Test
    fun policyAllowsGlowOnlyWithEveryRequiredCondition() {
        assertTrue(HomeAlbumGlowPolicy.allows(playing = true, environment = allowedEnvironment()))
    }

    @Test
    fun policyRejectsStoppedPlayback() {
        assertFalse(HomeAlbumGlowPolicy.allows(playing = false, environment = allowedEnvironment()))
    }

    @Test
    fun policyRejectsDisabledStartupMotion() {
        assertFalse(
            HomeAlbumGlowPolicy.allows(
                playing = true,
                environment = allowedEnvironment().copy(startupMotionAllowed = false)
            )
        )
    }

    @Test
    fun policyRejectsDisabledGlowPreference() {
        assertFalse(
            HomeAlbumGlowPolicy.allows(
                playing = true,
                environment = allowedEnvironment().copy(glowEnabled = false)
            )
        )
    }

    @Test
    fun policyRejectsHotThermalState() {
        assertFalse(
            HomeAlbumGlowPolicy.allows(
                playing = true,
                environment = allowedEnvironment().copy(thermalHot = true)
            )
        )
    }

    @Test
    fun policyRejectsSpeedSuppression() {
        assertFalse(
            HomeAlbumGlowPolicy.allows(
                playing = true,
                environment = allowedEnvironment().copy(suppressedBySpeed = true)
            )
        )
    }

    @Test
    fun policyRejectsNativeRadio() {
        assertFalse(
            HomeAlbumGlowPolicy.allows(
                playing = true,
                environment = allowedEnvironment().copy(nativeRadioActive = true)
            )
        )
    }

    @Test
    fun policyRejectsReverseEvenAfterAnotherMusicUpdate() {
        assertFalse(
            HomeAlbumGlowPolicy.allows(
                playing = true,
                environment = allowedEnvironment().copy(reverseActive = true)
            )
        )
    }

    @Test
    fun controllerShowsAllowedPlayingStateAndSuppressesBlockedState() {
        val animator = FakeAnimatorPort()
        val controller = HomeAlbumGlowController(animator)

        controller.update(MusicManager.MusicState(reproduciendo = true), allowedEnvironment())
        controller.update(MusicManager.MusicState(reproduciendo = false), allowedEnvironment())

        assertEquals(listOf("show", "suppress"), animator.events)
    }

    @Test
    fun controllerDelegatesThermalIntervalAndLifecycleCleanup() {
        val animator = FakeAnimatorPort()
        val controller = HomeAlbumGlowController(animator)

        controller.updateFrameInterval(50L)
        controller.suppress()
        controller.onPause()
        controller.onDestroy()

        assertEquals(
            listOf("interval:50", "suppress", "suppress", "destroy"),
            animator.events
        )
    }

    private fun allowedEnvironment() = HomeAlbumGlowController.Environment(
        startupMotionAllowed = true,
        glowEnabled = true,
        thermalHot = false,
        suppressedBySpeed = false,
        nativeRadioActive = false,
        reverseActive = false
    )

    private class FakeAnimatorPort : HomeAlbumGlowAnimatorPort {
        val events = mutableListOf<String>()

        override fun show() {
            events += "show"
        }

        override fun suppress() {
            events += "suppress"
        }

        override fun updateFrameInterval(intervalMs: Long) {
            events += "interval:$intervalMs"
        }

        override fun destroy() {
            events += "destroy"
        }
    }
}

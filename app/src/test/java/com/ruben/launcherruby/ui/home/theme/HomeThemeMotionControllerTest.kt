package com.ruben.launcherruby.ui.home.theme

import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import com.ruben.launcherruby.ui.views.AnimatedGradientAnimationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeThemeMotionControllerTest {

    @Test fun deferredMapReplaysCurrentPolicyWithoutReconfiguringMusicOrBackground() {
        val port = FakePort()
        var current = allowedEnvironment()
        val controller = controller(port) { current }
        controller.applyMapMotionPreference()
        assertEquals(listOf("mapMotion:true"), port.actions)
        for (blocked in listOf(
            current.copy(startupMotionAllowed = false), current.copy(mapMotionEnabled = false),
            current.copy(thermalHot = true), current.copy(reverseActive = true),
            current.copy(suppressedBySpeed = true)
        )) {
            current = blocked
            port.actions.clear()
            controller.applyMapMotionPreference()
            assertEquals(listOf("mapMotion:false"), port.actions)
        }
        controller.onDestroy()
        port.actions.clear()
        controller.applyMapMotionPreference()
        assertTrue(port.actions.isEmpty())
    }

    @Test
    fun staticThemeRendersAndPausesWithoutApplyingMotion() {
        val port = FakePort()
        var environmentReads = 0
        val controller = HomeThemeMotionController(
            port = port,
            environment = {
                environmentReads++
                allowedEnvironment()
            },
            animatedBackgroundEnabled = { true }
        )

        controller.applyTheme("Dark", applyMotion = false, HomeThemeApplyReason.COLD_SHELL)

        assertEquals(
            listOf("theme:Dark:COLD_SHELL:true", "pauseBackground"),
            port.actions
        )
        assertEquals(0, environmentReads)
    }

    @Test
    fun disabledStartupMotionCalmsEveryDecorativeSurface() {
        val port = FakePort()
        val controller = controller(port) {
            allowedEnvironment().copy(startupMotionAllowed = false)
        }

        controller.onResume()
        port.actions.clear()
        controller.applyMotionPreference()

        assertEquals(
            listOf(
                "reevaluateBackdrop",
                "phoneMotion",
                "pauseBackground",
                "hideRadioWave",
                "mapMotion:false"
            ),
            port.actions
        )
    }

    @Test
    fun allowedMotionAppliesCanvasBackgroundRadioAndMap() {
        val port = FakePort()
        val controller = controller(port)

        controller.onResume()
        port.actions.clear()
        controller.applyMotionPreference()

        assertEquals(
            listOf(
                "reevaluateBackdrop",
                "canvas:medium:true",
                "resumeBackground",
                "phoneMotion",
                "manageRadioWave",
                "mapMotion:true"
            ),
            port.actions
        )
    }

    @Test
    fun reverseKeepsCanvasStaticAndSuppressesDecorations() {
        val port = FakePort()
        val controller = controller(port) { allowedEnvironment().copy(reverseActive = true) }

        controller.onResume()
        port.actions.clear()
        controller.applyMotionPreference()

        assertEquals(
            listOf(
                "reevaluateBackdrop",
                "canvas:medium:true",
                "pauseBackground",
                "phoneMotion",
                "hideRadioWave",
                "mapMotion:false"
            ),
            port.actions
        )
    }

    @Test
    fun animatedBackgroundRequiresPlaybackAndAmbientMotion() {
        val port = FakePort()
        var environment = allowedEnvironment().copy(musicPlaying = false)
        val controller = controller(port) { environment }

        controller.onResume()
        port.actions.clear()
        controller.updateAnimatedBackground()
        environment = environment.copy(musicPlaying = true)
        controller.updateAnimatedBackground()

        assertEquals(listOf("pauseBackground", "resumeBackground"), port.actions)
    }

    @Test
    fun dynamicThemePreservesExistingThemeThenMotionSequence() {
        val port = FakePort()
        val controller = controller(port)

        controller.onResume()
        port.actions.clear()
        controller.applyTheme("Sky Glass")

        assertEquals(
            listOf(
                "theme:Sky Glass:REGULAR:true",
                "clearPalette",
                "reevaluateBackdrop",
                "canvas:medium:true",
                "resumeBackground",
                "phoneMotion",
                "manageRadioWave",
                "mapMotion:true"
            ),
            port.actions
        )
    }

    @Test
    fun unchangedThemeKeepsArtworkPaletteButReevaluatesMotion() {
        val port = FakePort().apply { themeChanged = false }
        val controller = controller(port)
        controller.onResume()
        port.actions.clear()
        controller.applyTheme("Dark")
        assertFalse(port.actions.contains("clearPalette"))
        assertEquals(1, port.actions.count { it == "canvas:medium:true" })
        assertTrue(port.actions.contains("manageRadioWave"))
    }

    @Test
    fun resumeReevaluatesOnlyAnimatedBackground() {
        val port = FakePort()
        val controller = controller(port)

        controller.onResume()

        assertEquals(listOf("resumeBackground"), port.actions)
    }

    @Test
    fun pausedThemeKeepsStaticRenderingAndGatesOnlyBackground() {
        val port = FakePort()
        val controller = controller(port)

        controller.applyTheme("Paused")

        assertEquals(
            listOf(
                "theme:Paused:REGULAR:true",
                "clearPalette",
                "reevaluateBackdrop",
                "canvas:medium:true",
                "pauseBackground",
                "phoneMotion",
                "manageRadioWave",
                "mapMotion:true"
            ),
            port.actions
        )
    }

    @Test
    fun hostUnavailableClosesBackgroundUntilAHealthyResume() {
        val port = FakePort()
        var hostAlive = false
        val controller = HomeThemeMotionController(
            port = port,
            environment = ::allowedEnvironment,
            isHostAlive = { hostAlive }
        )

        controller.onResume()
        assertEquals(listOf("pauseBackground"), port.actions)

        hostAlive = true
        controller.onResume()
        assertEquals(listOf("pauseBackground", "resumeBackground"), port.actions)
    }

    @Test
    fun visibleAttachedBackgroundStaysStoppedAcrossLateEventsAfterPause() {
        val port = PolicyPort()
        val controller = controller(port)

        controller.onResume()
        assertTrue(port.isActuallyAnimating)

        controller.onPause()
        assertFalse(port.isActuallyAnimating)

        controller.applyTheme("Late theme")
        controller.applyMotionPreference()
        controller.updateAnimatedBackground()
        assertFalse(port.isActuallyAnimating)
        assertFalse(port.animationDesired)
    }

    @Test
    fun resumeRequiresEveryBackgroundEligibilityInput() {
        val denied = listOf(
            allowedEnvironment().copy(animatedBackgroundEnabled = false),
            allowedEnvironment().copy(startupMotionAllowed = false),
            allowedEnvironment().copy(ambientMotionEnabled = false),
            allowedEnvironment().copy(musicPlaying = false),
            allowedEnvironment().copy(thermalHot = true),
            allowedEnvironment().copy(suppressedBySpeed = true),
            allowedEnvironment().copy(reverseActive = true)
        )

        denied.forEach { environment ->
            val port = FakePort()
            HomeThemeMotionController(port, { environment }).onResume()

            assertEquals(listOf("pauseBackground"), port.actions)
        }
    }

    @Test
    fun reverseEntryPausesAndReverseExitWaitsForTheNextResume() {
        val port = PolicyPort()
        var environment = allowedEnvironment()
        val controller = HomeThemeMotionController(port, { environment })

        controller.onResume()
        assertTrue(port.isActuallyAnimating)

        environment = environment.copy(reverseActive = true)
        controller.updateAnimatedBackground()
        assertFalse(port.isActuallyAnimating)

        controller.onPause()
        environment = environment.copy(reverseActive = false)
        controller.applyMotionPreference()

        assertFalse(port.isActuallyAnimating)
        assertFalse(port.animationDesired)

        controller.onResume()
        assertTrue(port.isActuallyAnimating)
    }

    @Test
    fun profileBackgroundDisableBeforeResumeStaysStoppedUntilTheNextEnabledResume() {
        val port = PolicyPort()
        var environment = allowedEnvironment()
        val controller = HomeThemeMotionController(port, { environment })

        controller.onResume()
        controller.onPause()
        environment = environment.copy(animatedBackgroundEnabled = false)
        controller.onResume()
        assertFalse(port.isActuallyAnimating)

        environment = environment.copy(animatedBackgroundEnabled = true)
        controller.onPause()
        controller.onResume()
        assertTrue(port.isActuallyAnimating)
    }

    @Test
    fun destroyedControllerIsTerminalAndDoesNotReadEnvironmentOrPortAgain() {
        val port = FakePort()
        var environmentReads = 0
        val controller = HomeThemeMotionController(
            port = port,
            environment = {
                environmentReads++
                allowedEnvironment()
            }
        )

        controller.onResume()
        environmentReads = 0
        port.actions.clear()
        controller.onDestroy()
        controller.onDestroy()
        controller.onPause()
        controller.onResume()
        controller.applyTheme("Ignored")
        controller.applyMotionPreference()
        controller.applyCanvasMode()
        controller.updateAnimatedBackground()

        assertEquals(listOf("pauseBackground"), port.actions)
        assertEquals(0, environmentReads)
    }

    @Test
    fun powerAwakeFalseBlocksDecorativeAndMapMotionAndRestoreGlobalPreservesDynamicState() {
        val port = FakePort()
        var env = allowedEnvironment().copy(powerAwake = false)
        val controller = controller(port) { env }

        controller.onResume()
        port.actions.clear()
        controller.applyMotionPreference()

        assertEquals(
            listOf(
                "reevaluateBackdrop",
                "canvas:medium:true",
                "pauseBackground",
                "phoneMotion",
                "hideRadioWave",
                "mapMotion:false"
            ),
            port.actions
        )

        port.actions.clear()
        controller.restoreGlobalBackground("Dark")
        assertEquals(listOf("restoreGlobal:Dark"), port.actions)
        controller.onDestroy()
        port.actions.clear()
        controller.restoreGlobalBackground("Light")
        assertTrue(port.actions.isEmpty())
    }

    private fun controller(
        port: HomeThemeMotionPort,
        environment: () -> HomeThemeMotionController.Environment = ::allowedEnvironment
    ) = HomeThemeMotionController(port, environment)

    private fun allowedEnvironment() = HomeThemeMotionController.Environment(
        animatedBackgroundEnabled = true,
        canvasIntensity = "medium",
        musicCanvasActive = true,
        startupMotionAllowed = true,
        ambientMotionEnabled = true,
        musicPlaying = true,
        mapMotionEnabled = true,
        thermalHot = false,
        suppressedBySpeed = false,
        reverseActive = false
    )

    private class FakePort : HomeThemeMotionPort {
        val actions = mutableListOf<String>()
        var themeChanged = true

        override fun renderTheme(
            theme: String,
            reason: HomeThemeApplyReason,
            animatedBackgroundEnabled: Boolean,
            onlyIfChanged: Boolean
        ): Boolean {
            actions += "theme:$theme:$reason:$animatedBackgroundEnabled"
            return themeChanged
        }

        override fun clearDynamicPalette() { actions += "clearPalette" }
        override fun restoreGlobalBackground(theme: String) { actions += "restoreGlobal:$theme" }
        override fun reevaluateBackdropTransition() { actions += "reevaluateBackdrop" }
        override fun applyCanvas(intensity: String, active: Boolean) {
            actions += "canvas:$intensity:$active"
        }
        override fun resumeAnimatedBackground() { actions += "resumeBackground" }
        override fun pauseAnimatedBackground() { actions += "pauseBackground" }
        override fun notifyPhoneMotionPolicy() { actions += "phoneMotion" }
        override fun manageRadioWave() { actions += "manageRadioWave" }
        override fun hideRadioWave() { actions += "hideRadioWave" }
        override fun setMapDecorativeMotion(enabled: Boolean) {
            actions += "mapMotion:$enabled"
        }
    }

    private class PolicyPort : HomeThemeMotionPort {
        var animationDesired = false
            private set
        var isActuallyAnimating = false
            private set

        private fun recompute() {
            isActuallyAnimating = AnimatedGradientAnimationPolicy.shouldAnimate(
                animationDesired = animationDesired,
                attachedToWindow = true,
                windowVisible = true,
                viewVisible = true
            )
        }

        override fun renderTheme(
            theme: String,
            reason: HomeThemeApplyReason,
            animatedBackgroundEnabled: Boolean,
            onlyIfChanged: Boolean
        ) = true

        override fun clearDynamicPalette() = Unit
        override fun reevaluateBackdropTransition() = Unit
        override fun applyCanvas(intensity: String, active: Boolean) = Unit
        override fun resumeAnimatedBackground() {
            animationDesired = true
            recompute()
        }
        override fun pauseAnimatedBackground() {
            animationDesired = false
            recompute()
        }
        override fun notifyPhoneMotionPolicy() = Unit
        override fun manageRadioWave() = Unit
        override fun hideRadioWave() = Unit
        override fun setMapDecorativeMotion(enabled: Boolean) = Unit
    }
}

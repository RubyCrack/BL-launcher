package com.ruben.launcherruby.ui.home.theme

import com.ruben.launcherruby.ui.home.startup.HomeThemeApplyReason
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeThemeMotionControllerTest {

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

        controller.applyMotionPreference()

        assertEquals(
            listOf(
                "reevaluateBackdrop",
                "phoneMotion",
                "pauseBackground",
                "suppressGlow",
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

        controller.applyMotionPreference()

        assertEquals(
            listOf(
                "reevaluateBackdrop",
                "canvas:medium:true",
                "pauseBackground",
                "phoneMotion",
                "suppressGlow",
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

        controller.updateAnimatedBackground()
        environment = environment.copy(musicPlaying = true)
        controller.updateAnimatedBackground()

        assertEquals(listOf("pauseBackground", "resumeBackground"), port.actions)
    }

    @Test
    fun dynamicThemePreservesExistingThemeThenMotionSequence() {
        val port = FakePort()
        val controller = controller(port)

        controller.applyTheme("Sky Glass")

        assertEquals(
            listOf(
                "theme:Sky Glass:REGULAR:true",
                "clearPalette",
                "canvas:medium:true",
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

    private fun controller(
        port: FakePort,
        environment: () -> HomeThemeMotionController.Environment = ::allowedEnvironment
    ) = HomeThemeMotionController(port, environment)

    private fun allowedEnvironment() = HomeThemeMotionController.Environment(
        animatedBackgroundEnabled = true,
        canvasIntensity = "medium",
        musicCanvasActive = true,
        startupMotionAllowed = true,
        ambientMotionEnabled = true,
        musicPlaying = true,
        glowEnabled = true,
        mapMotionEnabled = true,
        thermalHot = false,
        suppressedBySpeed = false,
        reverseActive = false
    )

    private class FakePort : HomeThemeMotionPort {
        val actions = mutableListOf<String>()

        override fun renderTheme(
            theme: String,
            reason: HomeThemeApplyReason,
            animatedBackgroundEnabled: Boolean
        ) {
            actions += "theme:$theme:$reason:$animatedBackgroundEnabled"
        }

        override fun clearDynamicPalette() { actions += "clearPalette" }
        override fun reevaluateBackdropTransition() { actions += "reevaluateBackdrop" }
        override fun applyCanvas(intensity: String, active: Boolean) {
            actions += "canvas:$intensity:$active"
        }
        override fun resumeAnimatedBackground() { actions += "resumeBackground" }
        override fun pauseAnimatedBackground() { actions += "pauseBackground" }
        override fun notifyPhoneMotionPolicy() { actions += "phoneMotion" }
        override fun suppressAlbumGlow() { actions += "suppressGlow" }
        override fun manageRadioWave() { actions += "manageRadioWave" }
        override fun hideRadioWave() { actions += "hideRadioWave" }
        override fun setMapDecorativeMotion(enabled: Boolean) {
            actions += "mapMotion:$enabled"
        }
    }
}

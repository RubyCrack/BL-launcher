package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Compiled lifecycle and live-motion wiring for the vinyl safety boundary. */
class HomeVinylIntegrationContractTest {
    @Test
    fun successfulResumeActivatesVinylOnlyAfterProfileAndPresentationRestore() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onResume();"),
            JavapBytecode.invocation("HomeResumeCoordinator.resume:"),
            JavapBytecode.invocation("HomeVinylController.onResume:")
        )
    }

    @Test
    fun failedResumeClosesVinylBeforeStartupCanPublishState() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onResume();"),
            JavapBytecode.invocation("HomeResumeCoordinator.resume:"),
            JavapBytecode.invocation("HomeVinylController.onPause:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:")
        )
    }

    @Test
    fun pauseClosesVinylBeforeStatePublishingCallbacks() {
        JavapBytecode.assertInOrder(
            homeMethod("protected void onPause();"),
            JavapBytecode.invocation("HomeRadioWaveController.detener:"),
            JavapBytecode.invocation("HomeVinylController.onPause:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:"),
            JavapBytecode.invocation("MusicManager.onHomeForegroundChanged:")
        )
    }

    @Test
    fun freeformCardKeepsVisibleMusicMotionUntilHomeIsStopped() {
        val home = java.io.File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
        val pause = home.substringAfter("override fun onPause() {").substringBefore("override fun onStop() {")
        val stop = home.substringAfter("override fun onStop() {").substringBefore("@Suppress(\"DEPRECATION\")")

        assertTrue(pause.contains("if (!keepVisibleCardMusic) {\n            mediaCoordinator.vinylController.onPause()"))
        assertTrue(pause.contains("dashboardCoordinator.themeMotionController.onPause()\n        }"))
        assertTrue(stop.indexOf("mediaCoordinator.vinylController.onPause()") < stop.lastIndexOf("super.onStop()"))
        assertTrue(stop.indexOf("dashboardCoordinator.themeMotionController.onPause()") < stop.lastIndexOf("super.onStop()"))
    }

    @Test
    fun vinylMotionProviderReadsStartupSpeedAndLiveReverseState() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(MEDIA, "private final boolean vinylMotionAllowed();"),
            JavapBytecode.invocation("Output.getStartupMotionAllowed:"),
            JavapBytecode.invocation("Output.getMotionSuppressedBySpeed:"),
            JavapBytecode.invocation("JancarMcuEventMonitor.getState:"),
            JavapBytecode.invocation("StateFlow.getValue:"),
            JavapBytecode.invocation("McuState.getReverseActive:")
        )
    }

    @Test
    fun reverseChangesNotifyVinylImmediately() {
        JavapBytecode.assertInOrder(
            homeMethod("public final void aplicarEstadoMarchaAtras\$app(boolean);"),
            JavapBytecode.invocation("Output.getUpdateVinylMotion:"),
            JavapBytecode.invocation("Function0.invoke:"),
            JavapBytecode.invocation("Output.getReevaluateBackdrop:"),
            JavapBytecode.invocation("Function0.invoke:")
        )
        val home = java.io.File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
        assertTrue(home.contains("updateVinylMotion = { mediaCoordinator.vinylController.onMotionPolicyChanged() }"))
        assertTrue(home.contains("reevaluateBackdrop = { mediaCoordinator.albumArtController.reevaluateBackdropTransition() }"))
    }

    @Test
    fun speedCalmPathNotifiesVinylBeforeOtherDecorations() {
        val calm = JavapBytecode.methodContainingInvocation(
            JavapBytecode.HOME_ACTIVITY,
            "createTelemetryThermalBudget\$lambda",
            JavapBytecode.invocation("HomeVinylController.onMotionPolicyChanged:")
        )

        JavapBytecode.assertInOrder(
            calm,
            JavapBytecode.invocation("HomeVinylController.onMotionPolicyChanged:"),
            JavapBytecode.invocation("HomeAlbumArtController.reevaluateBackdropTransition:")
        )
    }

    @Test
    fun themeMotionPhoneCallbackAlsoReevaluatesVinylForStartupAndSpeedRecovery() {
        val phoneMotion = JavapBytecode.methodContainingInvocation(
            JavapBytecode.HOME_DASHBOARD,
            "_get_themeMotionController_\$lambda",
            JavapBytecode.invocation("Output.getUpdateVinylMotion:")
        )

        JavapBytecode.assertInOrder(
            phoneMotion,
            JavapBytecode.invocation("HomePhoneCardController.onMotionPolicyChanged:"),
            JavapBytecode.invocation("Output.getUpdateVinylMotion:"),
            JavapBytecode.invocation("Function0.invoke:")
        )
    }

    @Test
    fun resumeSuccessBranchContainsVinylActivationAndFailureBranchClosesIt() {
        val instructions = JavapBytecode.instructions(homeMethod("protected void onResume();"))
        val success = instructions.indexOfFirst {
            it.opcode == "getstatic" && it.operand.contains("HomeResumeResult.RESUMED:")
        }
        assertTrue(success >= 0)
        val branch = instructions[success + 1]
        assertEquals("if_acmpne", branch.opcode)
        val activate = instructions.first { it.operand.contains("HomeVinylController.onResume:") }
        val close = instructions.first { it.operand.contains("HomeVinylController.onPause:") }
        assertTrue(branch.offset < activate.offset)
        assertTrue(requireNotNull(branch.branchTarget) > activate.offset)
        assertTrue(requireNotNull(branch.branchTarget) <= close.offset)
    }

    private fun homeMethod(signature: String) = JavapBytecode.homePresentationMethod(signature)

    private companion object {
        const val MEDIA = "com.ruben.launcherruby.ui.home.music.HomeMediaCoordinator"
        const val HOME = "com.ruben.launcherruby.ui.activities.HomeActivity"
    }
}

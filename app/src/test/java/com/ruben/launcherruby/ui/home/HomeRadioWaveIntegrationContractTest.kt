package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Compiled wiring checks for the lifecycle and safety boundary around the radio wave. */
class HomeRadioWaveIntegrationContractTest {
    @Test
    fun successfulResumeActivatesTheWaveOnlyAfterResumeCoordinator() {
        val method = JavapBytecode.method(HOME, "protected void onResume();")

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeResumeCoordinator.resume:"),
            JavapBytecode.invocation("HomeRadioWaveController.onResume:")
        )
    }

    @Test
    fun unsuccessfulResumeFailsClosedBeforeTheStagedStartupCancellation() {
        val method = JavapBytecode.method(HOME, "protected void onResume();")

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeResumeCoordinator.resume:"),
            JavapBytecode.invocation("HomeRadioWaveController.detener:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:")
        )
    }

    @Test
    fun radioWaveStopsBeforeAnyPauseCallbacksCanPublishState() {
        val method = JavapBytecode.method(HOME, "protected void onPause();")

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeRadioWaveController.detener:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:"),
            JavapBytecode.invocation("MusicManager.onHomeForegroundChanged:")
        )
    }

    @Test
    fun radioWaveEnvironmentReadsHostStartupSpeedAndLiveReverseState() {
        val method = JavapBytecode.method(
            HOME,
            "private final com.ruben.launcherruby.ui.home.music.HomeRadioWaveController\$Environment " +
                "radioWaveEnvironment();"
        )

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("isFinishing:"),
            JavapBytecode.invocation("isDestroyed:"),
            JavapBytecode.invocation("isStartupMotionAllowed:"),
            JavapBytecode.invocation("HomeThermalBudgetController.getMotionSuppressedBySpeed:"),
            JavapBytecode.invocation("JancarMcuEventMonitor.getState:"),
            JavapBytecode.invocation("StateFlow.getValue:"),
            JavapBytecode.invocation("McuState.getReverseActive:")
        )
    }

    @Test
    fun androidWaveAdapterStopsTheViewAndReleasesVisualizer() {
        val method = JavapBytecode.method(
            "com.ruben.launcherruby.ui.home.music.AndroidHomeRadioWavePort",
            "public void stop();"
        )

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeViews.getRadioWaveView:"),
            JavapBytecode.invocation("RadioWaveView.detener:")
        )
    }

    @Test
    fun onlySuccessfulResumeReachesActivationAndFailureReachesStop() {
        val instructions = JavapBytecode.instructions(
            JavapBytecode.method(HOME, "protected void onResume();")
        )
        val success = instructions.indexOfFirst {
            it.opcode == "getstatic" && it.operand.contains("HomeResumeResult.RESUMED:")
        }
        assertTrue(success >= 0)
        val branch = instructions[success + 1]
        assertEquals("if_acmpne", branch.opcode)
        val activate = instructions.first { it.operand.contains("HomeRadioWaveController.onResume:") }
        val stop = instructions.first { it.operand.contains("HomeRadioWaveController.detener:") }
        assertTrue(branch.offset < activate.offset)
        assertTrue(requireNotNull(branch.branchTarget) > activate.offset)
        assertTrue(requireNotNull(branch.branchTarget) <= stop.offset)
        val skipFailure = instructions.first { it.offset > activate.offset && it.opcode == "goto" }
        assertTrue(requireNotNull(skipFailure.branchTarget) > stop.offset)
    }

    @Test
    fun constructionConnectsTheLiveEnvironmentProvider() {
        val construction = JavapBytecode.methodContainingInvocation(
            HOME, "radioWaveController_delegate",
            JavapBytecode.invocation("HomeRadioWaveController.\"<init>\":")
        )
        val providerClass = JavapBytecode.instructions(construction).single {
            it.opcode == "new" && it.operand.contains("HomeActivity\$radioWaveController")
        }.operand.substringAfter("// class ").replace('/', '.')
        JavapBytecode.assertInOrder(
            JavapBytecode.method(providerClass,
                "public final com.ruben.launcherruby.ui.home.music.HomeRadioWaveController\$Environment invoke();"),
            JavapBytecode.invocation("access\$radioWaveEnvironment:")
        )
        val start = JavapBytecode.method(HOME, "protected void onStart();")
        assertFalse(start.contains("HomeRadioWaveController.onResume:"))
    }

    private companion object {
        const val HOME = "com.ruben.launcherruby.ui.activities.HomeActivity"
    }
}

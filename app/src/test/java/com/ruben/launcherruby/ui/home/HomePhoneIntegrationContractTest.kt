package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePhoneIntegrationContractTest {
    @Test fun onlySuccessfulResumeEnablesPhoneMotion() {
        val code = JavapBytecode.instructions(method("protected void onResume();"))
        val result = code.indexOfFirst { it.opcode == "getstatic" && it.operand.contains("HomeResumeResult.RESUMED:") }
        assertTrue(result >= 0)
        val branch = code[result + 1]
        assertEquals("if_acmpne", branch.opcode)
        val begin = code.first { it.operand.contains("HomePhoneCardController.onResume:") }
        val stop = code.first { it.operand.contains("HomePhoneCardController.stop:") }
        assertTrue(branch.offset < begin.offset)
        assertTrue(requireNotNull(branch.branchTarget) > begin.offset)
        assertTrue(requireNotNull(branch.branchTarget) <= stop.offset)
        JavapBytecode.assertInOrder(method("protected void onResume();"),
            JavapBytecode.invocation("HomeResumeCoordinator.resume:"),
            JavapBytecode.invocation("HomeThemeMotionController.onResume:"),
            JavapBytecode.invocation("HomePhoneCardController.onResume:"),
            JavapBytecode.invocation("HomePhoneCardController.stop:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:"))
    }

    @Test fun visibleMultiWindowPausesMotionAndOnlyStopEndsPhoneCollection() {
        val pause = method("protected void onPause();")
        val presentation = method("private final void pauseHomePresentation(boolean);")
        assertTrue(pause.contains("pauseHomePresentation:"))
        assertTrue(!pause.contains("HomePhoneCardController.stop:"))
        assertTrue(!presentation.contains("HomePhoneCardController.stop:"))
        JavapBytecode.assertInOrder(presentation,
            JavapBytecode.invocation("HomeThemeMotionController.onPause:"),
            JavapBytecode.invocation("HomePhoneCardController.onPause:"))
        JavapBytecode.assertInOrder(method("protected void onStop();"),
            JavapBytecode.invocation("pauseHomePresentation:"),
            JavapBytecode.invocation("HomePhoneCardController.stop:"),
            JavapBytecode.invocation("AppCompatActivity.onStop:"))
    }

    @Test fun destroyIsTerminalBeforeOtherOwnerCallbacks() {
        JavapBytecode.assertInOrder(method("protected void onDestroy();"),
            JavapBytecode.invocation("HomePhoneCardController.onDestroy:"),
            JavapBytecode.invocation("HomeThemeMotionController.onDestroy:"),
            JavapBytecode.invocation("HomeStagedStartupController.onDestroyed:"))
    }

    @Test fun motionProviderReadsLiveReverseWithStartupPermission() {
        val provider = JavapBytecode.methodContainingInvocation(JavapBytecode.HOME_DASHBOARD,
            "_get_phoneCardController_\$lambda", JavapBytecode.invocation("JancarMcuEventMonitor.getState:"))
        JavapBytecode.assertInOrder(provider,
            JavapBytecode.invocation("isStartupMotionAllowed\$app:"),
            JavapBytecode.invocation("JancarMcuEventMonitor.getState:"),
            JavapBytecode.invocation("StateFlow.getValue:"),
            JavapBytecode.invocation("McuState.getReverseActive:"))
    }

    @Test fun phoneControllerReceivesHostLivenessProvider() {
        val provider = JavapBytecode.methodContainingInvocation(JavapBytecode.HOME_DASHBOARD,
            "_get_phoneCardController_\$lambda", JavapBytecode.invocation("isFinishing:"))
        JavapBytecode.assertInOrder(provider,
            JavapBytecode.invocation("isFinishing:"), JavapBytecode.invocation("isDestroyed:"))
    }

    @Test fun realViewRenderingAppliesTheSameBackgroundDecision() {
        val render = JavapBytecode.method("com.ruben.launcherruby.ui.home.HomePhoneCardController",
            "private final void render(com.ruben.launcherruby.features.phone.CallCardState);")
        JavapBytecode.assertInOrder(render,
            JavapBytecode.invocation("ThemeManager.getThemeColors:"),
            JavapBytecode.invocation("AnimatedGradientView.setMaxColorChannel:"),
            JavapBytecode.invocation("AnimatedGradientView.setColores:"),
            JavapBytecode.invocation("applyBackgroundMotion:"))
    }

    private fun method(signature: String) = JavapBytecode.homePresentationMethod(signature)
    private companion object { const val HOME = "com.ruben.launcherruby.ui.activities.HomeActivity" }
}

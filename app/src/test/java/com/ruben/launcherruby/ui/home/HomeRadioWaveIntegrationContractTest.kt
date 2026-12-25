package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Compiled wiring checks for the lifecycle and safety boundary around the radio wave. */
class HomeRadioWaveIntegrationContractTest {
    @Test
    fun successfulResumeActivatesTheWaveOnlyAfterResumeCoordinator() {
        val method = JavapBytecode.homePresentationMethod("protected void onResume();")

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeResumeCoordinator.resume:"),
            JavapBytecode.invocation("HomeRadioWaveController.onResume:")
        )
    }

    @Test
    fun unsuccessfulResumeFailsClosedBeforeTheStagedStartupCancellation() {
        val method = JavapBytecode.homePresentationMethod("protected void onResume();")

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeResumeCoordinator.resume:"),
            JavapBytecode.invocation("HomeRadioWaveController.detener:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:")
        )
    }

    @Test
    fun freeformPauseKeepsWaveEligibleButOtherPauseCallbacksStillRun() {
        val method = JavapBytecode.homePresentationMethod("protected void onPause();")
        val source = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
        val pause = source.substringAfter("override fun onPause() {").substringBefore("override fun onStop() {")

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeRadioWaveController.detener:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:"),
            JavapBytecode.invocation("MusicManager.onHomeForegroundChanged:")
        )
        assertTrue(pause.contains("dashboardCoordinator.isCardFreeformActive &&\n            dashboardCoordinator.hasFreeformTapExclusion"))
        assertTrue(pause.contains("if (!keepVisibleCardMusic) mediaCoordinator.radioWaveController.detener()"))
        assertTrue(pause.contains("if (!keepVisibleCardMusic) mediaCoordinator.pauseLibrary()"))
    }

    @Test
    fun stoppedHomeClosesWaveBeforeFreeformStateIsCleared() {
        val method = JavapBytecode.homePresentationMethod("protected void onStop();")

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("HomeRadioWaveController.detener:"),
            JavapBytecode.invocation("HomeDashboardCoordinator.clearFreeformTapExclusion\$app:"),
            JavapBytecode.invocation("AppCompatActivity.onStop:")
        )
    }

    @Test
    fun powerOnReevaluatesRadioOnceInResumedHomeAndVisibleStartedFreeform() {
        val source = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
        val powerChanged = source.substringAfter("onPowerChanged = { awake ->")
            .substringBefore("onReverseChanged =")
        val startedBranch = powerChanged.substringAfter("lifecycle.currentState == Lifecycle.State.STARTED\n                ) {")
            .substringBefore("} else if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)")
        val resumedBranch = powerChanged.substringAfter("Lifecycle.State.RESUMED) && mediaCoordinator.hostResumed) {")

        assertTrue(powerChanged.substringBefore("} else if (").contains("mediaCoordinator.hideRadioWaveIfBound()"))
        assertTrue(powerChanged.contains("dashboardCoordinator.isCardFreeformActive &&"))
        assertTrue(powerChanged.contains("dashboardCoordinator.hasFreeformTapExclusion &&"))
        assertTrue(startedBranch.contains("mediaCoordinator.resumeVinylIfBound()"))
        assertTrue(startedBranch.contains("mediaCoordinator.resumeArtworkIfBound()"))
        assertTrue(startedBranch.contains("mediaCoordinator.syncProgressIfBound(musicManager.state.value)"))
        for (branch in listOf(startedBranch, resumedBranch)) {
            assertEquals(1, branch.lineSequence().count { it.trim() == "dashboardCoordinator.themeMotionController.applyMotionPreference()" })
            assertFalse(branch.contains("radioWaveController.gestionar("))
            assertFalse(branch.contains("mediaCoordinator.updateMiniEqualizerMotion()"))
        }
        assertFalse(startedBranch.contains("activeDashboard"))
        assertFalse(startedBranch.contains(".resume()"))
    }

    @Test
    fun reverseEntryHidesImmediatelyAndForwardReevaluatesRadioOnce() {
        val source = File("src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt").readText()
        val reverse = source.substringAfter("internal fun aplicarEstadoMarchaAtras(")
            .substringBefore("\n    }")
        val (entry, forward) = reverse.split("} else {", limit = 2)

        assertTrue(entry.contains("output?.hideWave?.invoke()"))
        assertEquals(1, forward.lineSequence().count { it.trim() == "themeMotionController.applyMotionPreference()" })
        assertFalse(forward.contains("output?.manageWave"))
        for (effect in listOf("updateMiniEqualizer", "updateVinylMotion", "reevaluateBackdrop")) {
            assertTrue(entry.contains("output?.$effect?.invoke()"))
            assertFalse(forward.contains("output?.$effect?.invoke()"))
        }
    }

    @Test
    fun radioWaveEnvironmentReadsHostStartupSpeedAndLiveReverseState() {
        val method = JavapBytecode.method(
            MEDIA,
            "private final com.ruben.launcherruby.ui.home.music.HomeRadioWaveController\$Environment " +
                "radioWaveEnvironment();"
        )

        JavapBytecode.assertInOrder(
            method,
            JavapBytecode.invocation("isHostGone:"),
            JavapBytecode.invocation("Output.getStartupMotionAllowed:"),
            JavapBytecode.invocation("Output.getMotionSuppressedBySpeed:"),
            JavapBytecode.invocation("JancarMcuEventMonitor.getState:"),
            JavapBytecode.invocation("StateFlow.getValue:"),
            JavapBytecode.invocation("McuState.getReverseActive:")
        )
    }

    @Test
    fun androidWaveAdapterStopsTheViewAndReleasesVisualizer() {
        val portClass = "com.ruben.launcherruby.ui.home.music.AndroidHomeRadioWavePort"
        val stopMethod = JavapBytecode.method(portClass, "public void stop();")
        val waveMethod = JavapBytecode.method(
            portClass,
            "private final com.ruben.launcherruby.ui.views.RadioWaveView wave();"
        )

        JavapBytecode.assertInOrder(
            stopMethod,
            JavapBytecode.invocation("wave:"),
            JavapBytecode.invocation("RadioWaveView.detener:")
        )
        JavapBytecode.assertInOrder(
            waveMethod,
            JavapBytecode.invocation("HomeViews.getRadioWaveView:"),
            JavapBytecode.invocation("RadioWaveView.setAnimatorScaleChangeListener")
        )
    }

    @Test
    fun onlySuccessfulResumeReachesActivationAndFailureReachesStop() {
        val instructions = JavapBytecode.instructions(
            JavapBytecode.homePresentationMethod("protected void onResume();")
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
            MEDIA, "getRadioWaveController",
            JavapBytecode.invocation("HomeRadioWaveController.\"<init>\":")
        )
        val providerClass = JavapBytecode.instructions(construction).single {
            it.opcode == "new" && it.operand.contains("HomeMediaCoordinator\$radioWaveController")
        }.operand.substringAfter("// class ").replace('/', '.')
        JavapBytecode.assertInOrder(
            JavapBytecode.method(providerClass,
                "public final com.ruben.launcherruby.ui.home.music.HomeRadioWaveController\$Environment invoke();"),
            JavapBytecode.invocation("access\$radioWaveEnvironment:")
        )
        val liveness = JavapBytecode.method(MEDIA, "private final boolean isHostGone();")
        assertTrue(liveness.contains("isDestroyed:"))
        assertTrue(liveness.contains("isFinishing:"))
        val start = JavapBytecode.homePresentationMethod("protected void onStart();")
        assertFalse(start.contains("HomeRadioWaveController.onResume:"))
    }

    private companion object {
        const val MEDIA = "com.ruben.launcherruby.ui.home.music.HomeMediaCoordinator"
        const val HOME = "com.ruben.launcherruby.ui.activities.HomeActivity"
    }
}

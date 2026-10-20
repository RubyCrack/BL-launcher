package com.ruben.launcherruby.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Compiled wiring checks for the Home animated-background lifecycle boundary. */
class HomeBackgroundIntegrationContractTest {
    @Test
    fun successfulResumeActivatesBackgroundOnlyAfterTheResumeResultAndExistingDecorations() {
        val instructions = JavapBytecode.instructions(
            JavapBytecode.homePresentationMethod("protected void onResume();")
        )
        val success = instructions.indexOfFirst {
            it.opcode == "getstatic" && it.operand.contains("HomeResumeResult.RESUMED:")
        }
        assertTrue("onResume must branch on a successful resume", success >= 0)
        val branch = instructions[success + 1]
        assertEquals("if_acmpne", branch.opcode)
        val wave = instructions.first { it.operand.contains("HomeRadioWaveController.onResume:") }
        val vinyl = instructions.first { it.operand.contains("HomeVinylController.onResume:") }
        val background = instructions.first { it.operand.contains("HomeThemeMotionController.onResume:") }
        val close = instructions.first { it.operand.contains("HomeThemeMotionController.onPause:") }
        assertTrue(wave.offset < vinyl.offset)
        assertTrue(vinyl.offset < background.offset)
        assertTrue(branch.offset < background.offset)
        assertTrue(requireNotNull(branch.branchTarget) > background.offset)
        assertTrue(requireNotNull(branch.branchTarget) <= close.offset)
    }

    @Test
    fun failedResumeClosesBackgroundBeforeStagedStartupCanPublishState() {
        JavapBytecode.assertInOrder(
            JavapBytecode.homePresentationMethod("protected void onResume();"),
            JavapBytecode.invocation("HomeResumeCoordinator.resume:"),
            JavapBytecode.invocation("HomeThemeMotionController.onPause:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:")
        )
    }

    @Test
    fun pauseClosesBackgroundBeforeForegroundAndStagedCallbacks() {
        JavapBytecode.assertInOrder(
            JavapBytecode.homePresentationMethod("protected void onPause();"),
            JavapBytecode.invocation("HomeVinylController.onPause:"),
            JavapBytecode.invocation("HomeThemeMotionController.onPause:"),
            JavapBytecode.invocation("HomeStagedStartupController.onPaused:"),
            JavapBytecode.invocation("MusicManager.onHomeForegroundChanged:")
        )
    }

    @Test
    fun destroyClosesBackgroundBeforeAnyStagedOrOtherOwnerCleanup() {
        JavapBytecode.assertInOrder(
            JavapBytecode.homePresentationMethod("protected void onDestroy();"),
            JavapBytecode.invocation("HomeThemeMotionController.onDestroy:"),
            JavapBytecode.invocation("HomeStagedStartupController.onDestroyed:"),
            JavapBytecode.invocation("AppCompatActivity.onDestroy:")
        )
    }

    @Test
    fun themeEnvironmentReadsLiveReverseState() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(
                JavapBytecode.HOME_DASHBOARD,
                "public final com.ruben.launcherruby.ui.home.theme.HomeThemeMotionController\$Environment " +
                    "themeMotionEnvironment\$app();"
            ),
            JavapBytecode.invocation("JancarMcuEventMonitor.getState:"),
            JavapBytecode.invocation("StateFlow.getValue:"),
            JavapBytecode.invocation("McuState.getReverseActive:")
        )
    }

    @Test
    fun themeMotionControllerReceivesHostLivenessProvider() {
        val source = java.io.File(
            "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt"
        ).readText()
        val normalized = source.replace(Regex("\\s+"), " ")
        assertTrue(
            Regex(
                "environment = ::themeMotionEnvironment, " +
                    "animatedBackgroundEnabled = \\{ prefsCache\\.animatedBgMode != Prefs\\.BG_MODE_OFF \\}, " +
                    "isHostAlive = \\{ !detached && activity != null && !host\\.isFinishing && !host\\.isDestroyed \\}"
            ).containsMatchIn(normalized)
        )
    }

    private companion object {
        const val HOME = "com.ruben.launcherruby.ui.activities.HomeActivity"
    }
}

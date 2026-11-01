package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.ui.home.JavapBytecode
import org.junit.Assert.assertTrue
import org.junit.Test

class MainDrawerLifecycleContractTest {
    @Test fun openingDrawerCancelsPendingPlaybackBeforeNavigation() {
        val callback = JavapBytecode.methodContainingInvocation(
            JavapBytecode.HOME_DOCK,
            "bind\$lambda",
            JavapBytecode.invocation("MusicManager.cancelPendingAutoResume:")
        )
        JavapBytecode.assertInOrder(callback,
            JavapBytecode.invocation("MusicManager.cancelPendingAutoResume:"),
            JavapBytecode.invocation("startActivity:"))
    }

    private fun method(activity: String, signature: String) = JavapBytecode.method(
        "com.ruben.launcherruby.ui.activities.$activity", signature
    )

    @Test fun selectorCancellationStopsBothAmbientAnimators() {
        val cancel = method("MainActivity", "private final void cancelarNavegacionPendiente();")
        assertTrue(cancel.contains("pararRespiracion:"))
        assertTrue(cancel.contains("AnimatedGradientView.pausarAnimador:"))
        for (callback in listOf("onPause", "onStop")) {
            assertTrue(method("MainActivity", "protected void $callback();")
                .contains("cancelarNavegacionPendiente:"))
        }
    }

    @Test fun drawerResumeResolvesMotionAndPauseStopsIt() {
        val resume = method("AppsActivity", "protected void onResume();")
        assertTrue(resume.contains("MotionSettingsManager.config:"))
        assertTrue(resume.contains("AnimatedGradientView.reanudarAnimador:"))
        assertTrue(resume.contains("AnimatedGradientView.pausarAnimador:"))
        assertTrue(method("AppsActivity", "protected void onPause();")
            .contains("AnimatedGradientView.pausarAnimador:"))
    }

    @Test fun drawerChecksLifecycleBeforeLaunchingAnIntent() {
        JavapBytecode.assertInOrder(
            method("AppsActivity", "private final void lanzarApp(com.ruben.launcherruby.models.AppInfo);"),
            JavapBytecode.invocation("Lifecycle.getCurrentState:"),
            JavapBytecode.invocation("Lifecycle\$State.isAtLeast:"),
            JavapBytecode.invocation("startActivity:")
        )
    }
}

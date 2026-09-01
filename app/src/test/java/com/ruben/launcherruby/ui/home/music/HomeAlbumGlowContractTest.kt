package com.ruben.launcherruby.ui.home.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HomeAlbumGlowContractTest {
    private val controller = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeAlbumGlowController.kt"
    ).readText()
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    @Test
    fun androidAnimatorPreservesVisualParametersAndFrameBudget() {
        listOf(
            "private class AndroidHomeAlbumGlowAnimatorPort(",
            "ValueAnimator.ofFloat(0.4f, 0.9f)",
            "duration = 3000L",
            "repeatMode = ValueAnimator.REVERSE",
            "repeatCount = ValueAnimator.INFINITE",
            "FrameIntervalGate(ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS)",
            "frameGate.shouldRun(SystemClock.uptimeMillis())",
            "view.alpha = 0.4f",
            "view.setLayerType(View.LAYER_TYPE_HARDWARE, null)",
            "view.setLayerType(View.LAYER_TYPE_NONE, null)"
        ).forEach { expected ->
            assertTrue("Missing glow animator contract: $expected", controller.contains(expected))
        }
    }

    @Test
    fun androidAnimatorStartsLazilyAndSuppressesSafely() {
        listOf(
            "if (animator == null && views.albumGlowView != null)",
            "if (views.albumGlowView?.visibility != View.VISIBLE)",
            "animator?.start()",
            "animator?.cancel()",
            "views.albumGlowView?.alpha = 0f",
            "views.albumGlowView?.visibility = View.GONE",
            "animator = null"
        ).forEach { expected ->
            assertTrue("Missing glow lifecycle contract: $expected", controller.contains(expected))
        }
    }

    @Test
    fun homeDelegatesGlowPolicyThermalBudgetAndLifecycle() {
        listOf(
            "HomeAlbumGlowController(views)",
            "albumGlowController::updateFrameInterval",
            "albumGlowController.suppress()",
            "albumGlowController.onPause()",
            "albumGlowController.onDestroy()",
            "updateGlow = ::actualizarGlowAnimador",
            "albumGlowController.update(",
            "HomeAlbumGlowController.Environment(",
            "startupMotionAllowed = isStartupMotionAllowed()",
            "glowEnabled = prefsCache.motion.glow",
            "thermalHot = thermalBudgetController.level == ThermalLevel.HOT",
            "suppressedBySpeed = thermalBudgetController.motionSuppressedBySpeed",
            "nativeRadioActive = nativeRadioPresentationController.isActive",
            "reverseActive = ultimoReverseActive == true"
        ).forEach { expected ->
            assertTrue("Missing Home glow delegation: $expected", activity.contains(expected))
        }
    }

    @Test
    fun homeNoLongerOwnsGlowAnimatorOrFrameGate() {
        listOf(
            "albumGlowAnimator",
            "albumGlowFrameGate",
            "ValueAnimator.ofFloat",
            "AnimatorListenerAdapter"
        ).forEach { removed ->
            assertFalse("Home still owns $removed", activity.contains(removed))
        }
    }
}

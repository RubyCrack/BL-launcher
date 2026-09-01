package com.ruben.launcherruby.ui.home.music

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.View
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.common.FrameIntervalGate
import com.ruben.launcherruby.ui.home.HomeViews

interface HomeAlbumGlowAnimatorPort {
    fun show()
    fun suppress()
    fun updateFrameInterval(intervalMs: Long)
    fun destroy()
}

internal object HomeAlbumGlowPolicy {
    fun allows(
        playing: Boolean,
        environment: HomeAlbumGlowController.Environment
    ): Boolean = playing &&
        environment.startupMotionAllowed &&
        environment.glowEnabled &&
        !environment.thermalHot &&
        !environment.suppressedBySpeed &&
        !environment.nativeRadioActive &&
        !environment.reverseActive
}

class HomeAlbumGlowController(
    private val animator: HomeAlbumGlowAnimatorPort
) {
    constructor(views: HomeViews) : this(AndroidHomeAlbumGlowAnimatorPort(views))

    data class Environment(
        val startupMotionAllowed: Boolean,
        val glowEnabled: Boolean,
        val thermalHot: Boolean,
        val suppressedBySpeed: Boolean,
        val nativeRadioActive: Boolean,
        val reverseActive: Boolean
    )

    fun update(state: MusicManager.MusicState, environment: Environment) {
        if (HomeAlbumGlowPolicy.allows(state.reproduciendo, environment)) {
            animator.show()
        } else {
            animator.suppress()
        }
    }

    fun updateFrameInterval(intervalMs: Long) {
        animator.updateFrameInterval(intervalMs)
    }

    fun suppress() {
        animator.suppress()
    }

    fun onPause() {
        animator.suppress()
    }

    fun onDestroy() {
        animator.destroy()
    }
}

private class AndroidHomeAlbumGlowAnimatorPort(
    private val views: HomeViews
) : HomeAlbumGlowAnimatorPort {
    private val frameGate = FrameIntervalGate(ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS)
    private var animator: ValueAnimator? = null

    override fun show() {
        if (animator == null && views.albumGlowView != null) {
            val view = views.albumGlowView ?: return
            animator = ValueAnimator.ofFloat(0.4f, 0.9f).apply {
                duration = 3000L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { valueAnimator ->
                    if (frameGate.shouldRun(SystemClock.uptimeMillis())) {
                        view.alpha = valueAnimator.animatedValue as Float
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationStart(animation: Animator) {
                        frameGate.reset()
                        view.alpha = 0.4f
                        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        view.setLayerType(View.LAYER_TYPE_NONE, null)
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        frameGate.reset()
                        view.setLayerType(View.LAYER_TYPE_NONE, null)
                    }
                })
            }
        }

        if (views.albumGlowView?.visibility != View.VISIBLE) {
            views.albumGlowView?.visibility = View.VISIBLE
            animator?.start()
        }
    }

    override fun suppress() {
        animator?.cancel()
        views.albumGlowView?.alpha = 0f
        views.albumGlowView?.visibility = View.GONE
    }

    override fun updateFrameInterval(intervalMs: Long) {
        frameGate.updateInterval(intervalMs)
    }

    override fun destroy() {
        suppress()
        animator = null
    }
}

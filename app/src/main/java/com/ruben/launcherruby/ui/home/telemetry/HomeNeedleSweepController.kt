package com.ruben.launcherruby.ui.home.telemetry

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator

internal data class NeedleSweepReading(val rpm: Int, val speed: Int)

/** Owns the one-shot startup gauge animation and its cancellation-safe completion. */
internal class HomeNeedleSweepController(
    private val applyValues: (rpm: Int, speed: Int) -> Unit,
    private val currentReading: () -> NeedleSweepReading?,
    private val isHostDestroyed: () -> Boolean,
    private val onCompleted: () -> Unit
) {
    var isActive = false
        private set

    private var hasPerformedSweep = false
    private var animatorSet: AnimatorSet? = null

    fun start(): Boolean {
        if (hasPerformedSweep) return false
        hasPerformedSweep = true
        isActive = true

        var wasCancelled = false
        val sweepUp = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SWEEP_UP_DURATION_MS
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                applyValues((MAX_RPM * fraction).toInt(), (MAX_SPEED * fraction).toInt())
            }
        }
        val sweepDown = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = SWEEP_DOWN_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                val fraction = animator.animatedValue as Float
                val reading = currentReading()
                val rpm = (MAX_RPM * fraction).toInt().coerceAtLeast(reading?.rpm ?: 0)
                val speed = (MAX_SPEED * fraction).toInt().coerceAtLeast(reading?.speed ?: 0)
                applyValues(rpm, speed)
            }
        }

        animatorSet = AnimatorSet().apply {
            playSequentially(sweepUp, sweepDown)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    wasCancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    isActive = false
                    animatorSet = null
                    if (NeedleSweepCompletionPolicy.shouldApplyFinalTelemetry(wasCancelled, isHostDestroyed())) {
                        onCompleted()
                    }
                }
            })
            start()
        }
        return true
    }

    fun cancel() {
        animatorSet?.cancel()
        animatorSet = null
        isActive = false
    }

    private companion object {
        const val MAX_RPM = 8_000
        const val MAX_SPEED = 240
        const val SWEEP_UP_DURATION_MS = 800L
        const val SWEEP_DOWN_DURATION_MS = 600L
    }
}

internal object NeedleSweepCompletionPolicy {
    fun shouldApplyFinalTelemetry(wasCancelled: Boolean, hostDestroyed: Boolean): Boolean =
        !wasCancelled && !hostDestroyed
}

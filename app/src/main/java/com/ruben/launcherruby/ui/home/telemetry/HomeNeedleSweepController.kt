package com.ruben.launcherruby.ui.home.telemetry

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ValueAnimator
import com.ruben.launcherruby.ui.common.UiMotionInterpolators
import com.ruben.launcherruby.core.thermal.ThermalLevel

internal data class NeedleSweepReading(var rpm: Int, var speed: Int)

/** Owns the one-shot startup gauge animation and its cancellation-safe completion. */
internal class HomeNeedleSweepController(
    private val applyValues: (rpm: Int, speed: Int) -> Unit,
    private val currentReading: () -> NeedleSweepReading?,
    private val isHostDestroyed: () -> Boolean,
    private val onCompleted: () -> Unit,
    private val canAnimate: () -> Boolean = { true }
) {
    var isActive = false
        private set

    private var hasPerformedSweep = false
    private var animatorSet: AnimatorSet? = null

    fun start(): Boolean {
        if (hasPerformedSweep || isHostDestroyed() || !canAnimate() || !ValueAnimator.areAnimatorsEnabled()) return false
        hasPerformedSweep = true
        isActive = true

        var wasCancelled = false
        val sweepUp = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SWEEP_UP_DURATION_MS
            interpolator = UiMotionInterpolators.automotive
            addUpdateListener { animator ->
                if (!canAnimate() || !ValueAnimator.areAnimatorsEnabled()) { cancelAndRestore(); return@addUpdateListener }
                val fraction = animator.animatedValue as Float
                applyValues((MAX_RPM * fraction).toInt(), currentReading()?.speed ?: 0)
            }
        }
        val sweepDown = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = SWEEP_DOWN_DURATION_MS
            interpolator = UiMotionInterpolators.automotive
            addUpdateListener { animator ->
                if (!canAnimate() || !ValueAnimator.areAnimatorsEnabled()) { cancelAndRestore(); return@addUpdateListener }
                val fraction = animator.animatedValue as Float
                val reading = currentReading()
                val rpm = (MAX_RPM * fraction).toInt().coerceAtLeast(reading?.rpm ?: 0)
                applyValues(rpm, reading?.speed ?: 0)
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
        }
        animatorSet?.start()
        return true
    }

    fun cancel() {
        animatorSet?.cancel()
        animatorSet = null
        isActive = false
    }

    fun cancelAndRestore() {
        val wasActive = isActive
        cancel()
        if (wasActive && !isHostDestroyed()) onCompleted()
    }

    companion object {
        internal fun allowsSweep(
            speedKmh: Int?,
            reverseActive: Boolean,
            thermalLevel: ThermalLevel,
            motionAllowed: Boolean
        ): Boolean = (speedKmh ?: 0) <= 0 && !reverseActive && thermalLevel == ThermalLevel.NORMAL && motionAllowed

        private const val MAX_RPM = 8_000
        private const val SWEEP_UP_DURATION_MS = 800L
        private const val SWEEP_DOWN_DURATION_MS = 600L
    }
}

internal object NeedleSweepCompletionPolicy {
    fun shouldApplyFinalTelemetry(wasCancelled: Boolean, hostDestroyed: Boolean): Boolean =
        !wasCancelled && !hostDestroyed
}

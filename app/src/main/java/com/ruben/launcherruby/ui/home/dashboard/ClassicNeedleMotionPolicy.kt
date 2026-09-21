package com.ruben.launcherruby.ui.home.dashboard

import kotlin.math.abs
import kotlin.math.roundToLong

internal data class ClassicNeedleMotionDecision(
    val fromFraction: Float,
    val toFraction: Float,
    val animate: Boolean,
    val durationMs: Long,
)

internal object ClassicNeedleMotionPolicy {
    private const val SNAP_DELTA = 0.001f
    private const val MIN_DURATION_MS = 140L
    private const val MAX_DURATION_MS = 280L

    fun resolve(currentFraction: Float, targetFraction: Float): ClassicNeedleMotionDecision {
        val fromFraction = currentFraction.coerceIn(0f, 1f)
        val toFraction = targetFraction.coerceIn(0f, 1f)
        val delta = abs(toFraction - fromFraction)

        if (delta < SNAP_DELTA) {
            return ClassicNeedleMotionDecision(
                fromFraction = fromFraction,
                toFraction = toFraction,
                animate = false,
                durationMs = 0L,
            )
        }

        val durationMs = (
            MIN_DURATION_MS + (MAX_DURATION_MS - MIN_DURATION_MS) * delta
        ).roundToLong().coerceIn(MIN_DURATION_MS, MAX_DURATION_MS)

        return ClassicNeedleMotionDecision(
            fromFraction = fromFraction,
            toFraction = toFraction,
            animate = true,
            durationMs = durationMs,
        )
    }
}

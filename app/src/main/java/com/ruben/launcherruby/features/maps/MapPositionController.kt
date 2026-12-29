package com.ruben.launcherruby.features.maps

import kotlin.math.max

internal class MapPositionController(
    private val maxAccuracyM: Float,
    private val movingSpeedThresholdMps: Float,
    private val stationaryMarkerDeadbandM: Float,
    private val cameraMovementThresholdM: Float,
    private val calmCameraMovementThresholdM: Float,
    private val cameraBearingThresholdDegrees: Float,
    private val cameraFrameIntervalMs: Long,
    private val calmCameraFrameIntervalMs: Long,
    private val minAnimationDurationMs: Long,
    private val maxAnimationDurationMs: Long,
    private val defaultAnimationDurationMs: Long = 950L
) {
    private var lastTickMs = 0L
    private var lastCameraFollowFrameMs = 0L
    var effectiveSpeedMps = 0f
        private set
    var animationDurationMs = defaultAnimationDurationMs
        private set

    fun acceptsLocation(hasAccuracy: Boolean, accuracyM: Float): Boolean =
        !hasAccuracy || (accuracyM.isFinite() && accuracyM in 0f..maxAccuracyM)

    fun resolveTick(nowMs: Long, gpsSpeedMps: Float, inferredDistanceM: Float) {
        val deltaMs = nowMs - lastTickMs
        val gpsSpeed = gpsSpeedMps.takeIf { it.isFinite() && it >= 0f } ?: 0f
        val inferredSpeedMps = if (lastTickMs > 0L && deltaMs in MIN_INFERENCE_INTERVAL_MS..MAX_INFERENCE_INTERVAL_MS) {
            val elapsedSeconds = deltaMs / 1_000f
            val rawInferredSpeed = inferredDistanceM
                .takeIf { it.isFinite() && it >= 0f }
                ?.div(elapsedSeconds)
                ?: 0f
            val maximumInferredSpeed = effectiveSpeedMps +
                elapsedSeconds * MAX_ACCELERATION_MPS2 +
                INFERENCE_UNCERTAINTY_MPS
            rawInferredSpeed.coerceAtMost(maximumInferredSpeed)
        } else {
            0f
        }
        if (lastTickMs > 0L) {
            animationDurationMs = deltaMs.coerceIn(minAnimationDurationMs, maxAnimationDurationMs)
        }
        lastTickMs = nowMs
        effectiveSpeedMps = max(gpsSpeed, inferredSpeedMps)
    }

    fun reset() {
        lastTickMs = 0L
        lastCameraFollowFrameMs = 0L
        effectiveSpeedMps = 0f
        animationDurationMs = defaultAnimationDurationMs
    }

    fun shouldAnimateMarker(speedMps: Float, distanceToTargetM: Float): Boolean =
        speedMps >= movingSpeedThresholdMps || distanceToTargetM >= stationaryMarkerDeadbandM

    fun shouldFollowMovingCamera(
        nowMs: Long,
        calm: Boolean,
        hasPreviousPosition: Boolean
    ): Boolean {
        val interval = publicationIntervalMs(calm)
        if (hasPreviousPosition && nowMs - lastCameraFollowFrameMs < interval) {
            return false
        }
        lastCameraFollowFrameMs = nowMs
        return true
    }

    fun publicationIntervalMs(calm: Boolean): Long =
        if (calm) calmCameraFrameIntervalMs else cameraFrameIntervalMs

    fun recordCameraFollowFrame(nowMs: Long) {
        lastCameraFollowFrameMs = nowMs
    }

    fun shouldMoveStationaryCamera(
        distanceM: Float,
        bearingDeltaDegrees: Float,
        calm: Boolean
    ): Boolean {
        val movementThreshold = if (calm) calmCameraMovementThresholdM else cameraMovementThresholdM
        return distanceM >= movementThreshold || bearingDeltaDegrees >= cameraBearingThresholdDegrees
    }

    private companion object {
        private const val MIN_INFERENCE_INTERVAL_MS = 100L
        // Displacement across a signal gap is not a current speed measurement.
        private const val MAX_INFERENCE_INTERVAL_MS = 5_000L
        private const val MAX_ACCELERATION_MPS2 = 10f
        private const val INFERENCE_UNCERTAINTY_MPS = 2f
    }
}

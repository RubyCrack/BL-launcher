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
        !hasAccuracy || accuracyM <= maxAccuracyM

    fun resolveTick(nowMs: Long, gpsSpeedMps: Float, inferredDistanceM: Float) {
        val deltaMs = nowMs - lastTickMs
        val inferredSpeedMps = if (lastTickMs > 0L && deltaMs > 0L) {
            inferredDistanceM / (deltaMs / 1_000f)
        } else {
            0f
        }
        if (lastTickMs > 0L) {
            animationDurationMs = deltaMs.coerceIn(minAnimationDurationMs, maxAnimationDurationMs)
        }
        lastTickMs = nowMs
        effectiveSpeedMps = max(gpsSpeedMps, inferredSpeedMps)
    }

    fun shouldAnimateMarker(speedMps: Float, distanceToTargetM: Float): Boolean =
        speedMps >= movingSpeedThresholdMps || distanceToTargetM >= stationaryMarkerDeadbandM

    fun shouldFollowMovingCamera(
        nowMs: Long,
        calm: Boolean,
        hasPreviousPosition: Boolean
    ): Boolean {
        val interval = if (calm) calmCameraFrameIntervalMs else cameraFrameIntervalMs
        if (hasPreviousPosition && nowMs - lastCameraFollowFrameMs < interval) {
            return false
        }
        lastCameraFollowFrameMs = nowMs
        return true
    }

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
}

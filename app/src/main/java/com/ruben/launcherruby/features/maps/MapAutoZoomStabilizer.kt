package com.ruben.launcherruby.features.maps

import kotlin.math.abs

/** Keeps short GPS speed spikes from changing the camera zoom on every fix. */
internal class MapAutoZoomStabilizer(
    private val cameraPolicy: MapCameraPolicy = MapCameraPolicy()
) {
    private companion object {
        private const val SPEED_SMOOTHING_MS = 1_200f
        private const val ZOOM_SETTLE_MS = 1_400L
        private const val MIN_ZOOM_CHANGE = 0.15f
    }

    private var smoothedSpeedKmh: Float? = null
    private var lastSampleMs: Long? = null
    private var acceptedZoom = cameraPolicy.resolveZoom(0f)
    private var pendingDirection = 0
    private var pendingSinceMs = 0L
    private var lastProfile: MapCameraProfile? = null

    fun resolve(speedKmh: Float, nowMs: Long): MapCameraProfile {
        val speed = speedKmh.takeIf { it.isFinite() && it >= 0f } ?: 0f
        val previousSpeed = smoothedSpeedKmh
        val previousSampleMs = lastSampleMs
        val elapsedMs = if (previousSampleMs == null) 0L else (nowMs - previousSampleMs).coerceAtLeast(0L)
        val smoothedSpeed = if (previousSpeed == null) {
            // The first GPS speed can be a startup outlier; keep the displayed fallback zoom.
            0f
        } else {
            previousSpeed + (speed - previousSpeed) * (elapsedMs / (SPEED_SMOOTHING_MS + elapsedMs))
        }
        smoothedSpeedKmh = smoothedSpeed
        if (previousSampleMs == null || nowMs > previousSampleMs) lastSampleMs = nowMs

        stabilizeZoom(cameraPolicy.resolveZoom(smoothedSpeed), cameraPolicy.resolveZoom(speed), nowMs)
        return cameraPolicy.resolve(smoothedSpeed, zoomOverride = acceptedZoom, previous = lastProfile)
            .also { lastProfile = it }
    }

    private fun stabilizeZoom(candidateZoom: Float, rawZoom: Float, nowMs: Long) {
        val candidateDelta = candidateZoom - acceptedZoom
        val rawDelta = rawZoom - acceptedZoom
        val direction = when {
            abs(candidateDelta) < MIN_ZOOM_CHANGE || abs(rawDelta) < MIN_ZOOM_CHANGE -> 0
            candidateDelta > 0f && rawDelta > 0f -> 1
            candidateDelta < 0f && rawDelta < 0f -> -1
            else -> 0
        }

        if (direction == 0) {
            pendingDirection = 0
        } else if (direction != pendingDirection) {
            pendingDirection = direction
            pendingSinceMs = nowMs
        } else if (nowMs - pendingSinceMs >= ZOOM_SETTLE_MS) {
            acceptedZoom = candidateZoom
            pendingDirection = 0
        }
    }
}

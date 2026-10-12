package com.ruben.launcherruby.features.maps

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.location.Location
import android.os.SystemClock
import android.view.animation.LinearInterpolator
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkEvent
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkHandle
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions

internal data class MarkerMotionUpdate(
    val cameraFrameHandledOrPending: Boolean
)

internal interface MapMarkerHandle {
    var position: LatLng
    var rotation: Float
    fun setIcon(icon: BitmapDescriptor)
    fun remove()
}

internal fun interface MapMarkerFactory {
    fun create(destination: LatLng, icon: BitmapDescriptor?): MapMarkerHandle?
}

internal interface MapMarkerAnimator {
    var duration: Long
    fun start()
    fun cancel()
    fun release()
}

internal fun interface MapMarkerAnimatorFactory {
    fun create(
        defaultDurationMs: Long,
        onFrame: (Float) -> Unit,
        onEnd: () -> Unit,
        onCancel: () -> Unit
    ): MapMarkerAnimator
}

internal class GoogleMapMarkerFactory(
    private val mapProvider: () -> GoogleMap?
) : MapMarkerFactory {
    override fun create(destination: LatLng, icon: BitmapDescriptor?): MapMarkerHandle? {
        val options = MarkerOptions()
            .position(destination)
            .anchor(0.5f, 0.5f)
            .flat(true)
            .zIndex(50f)
        icon?.let(options::icon)
        return mapProvider()?.addMarker(options)?.let(::GoogleMapMarkerHandle)
    }
}

private class GoogleMapMarkerHandle(
    private val marker: Marker
) : MapMarkerHandle {
    override var position: LatLng
        get() = marker.position
        set(value) {
            marker.position = value
        }
    override var rotation: Float
        get() = marker.rotation
        set(value) {
            marker.rotation = value
        }

    override fun setIcon(icon: BitmapDescriptor) {
        marker.setIcon(icon)
    }

    override fun remove() = marker.remove()
}

private object AndroidMapMarkerAnimatorFactory : MapMarkerAnimatorFactory {
    override fun create(
        defaultDurationMs: Long,
        onFrame: (Float) -> Unit,
        onEnd: () -> Unit,
        onCancel: () -> Unit
    ): MapMarkerAnimator = AndroidMapMarkerAnimator(
        defaultDurationMs = defaultDurationMs,
        onFrame = onFrame,
        onEnd = onEnd,
        onCancel = onCancel
    )
}

private class AndroidMapMarkerAnimator(
    defaultDurationMs: Long,
    onFrame: (Float) -> Unit,
    onEnd: () -> Unit,
    onCancel: () -> Unit
) : MapMarkerAnimator {
    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = defaultDurationMs
        interpolator = LinearInterpolator()
        addUpdateListener { valueAnimator -> onFrame(valueAnimator.animatedFraction) }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) = onEnd()
            override fun onAnimationCancel(animation: Animator) = onCancel()
        })
    }

    override var duration: Long
        get() = animator.duration
        set(value) {
            animator.duration = value
        }

    override fun start() = animator.start()
    override fun cancel() = animator.cancel()

    override fun release() {
        animator.removeAllUpdateListeners()
        animator.removeAllListeners()
        animator.cancel()
    }
}

/** Owns car-marker creation, interpolation and animator lifecycle. */
internal class MapMarkerMotionController(
    private val markerFactory: MapMarkerFactory,
    private val positionController: MapPositionController,
    private val shouldFollowCamera: () -> Boolean,
    private val onInitialPosition: (LatLng, Float) -> Boolean,
    private val onCameraFrame: (LatLng, Float) -> Unit,
    private val movingSpeedThresholdMps: Float,
    defaultAnimationDurationMs: Long,
    rotationThresholdDegrees: Float = 2f,
    movementThresholdDegrees: Double = 2.7e-6,
    private val publicationIntervalMs: () -> Long = { 50L },
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime,
    animatorFactory: MapMarkerAnimatorFactory = AndroidMapMarkerAnimatorFactory,
    private val work: MapWorkHandle? = null
) {
    private val frameResolver = MapMarkerFrameResolver(
        rotationThresholdDegrees = rotationThresholdDegrees,
        movementThresholdDegrees = movementThresholdDegrees
    )
    private val reusableFrame = MapMarkerFrame()
    private val animationEndGate = MapMarkerAnimationEndGate()
    private val distanceBuffer = FloatArray(1)

    private var paused = false
    private var iconDirty = false
    private var marker: MapMarkerHandle? = null
    private var icon: BitmapDescriptor? = null
    private var from: LatLng? = null
    private var target: LatLng? = null
    private var fromBearing = 0f
    private var targetBearing = 0f
    private var lastPublicationMs: Long? = null
    private var lastRenderedBearing = -1f
    private var lastRenderedLatitude = Double.MAX_VALUE
    private var lastRenderedLongitude = Double.MAX_VALUE

    private val animator = animatorFactory.create(
        defaultAnimationDurationMs,
        ::renderFrame,
        ::onAnimationEnd,
        ::onAnimationCancel
    )

    fun pause() {
        if (paused) return
        paused = true
        animator.cancel()
    }

    fun resume() {
        if (!paused) return
        paused = false
        val destination = target ?: return
        val existing = marker
        val currentMarker = existing ?: markerFactory.create(destination, icon)?.also { marker = it }
            ?: return
        if (existing != null && iconDirty) icon?.let(currentMarker::setIcon)
        iconDirty = false
        if (currentMarker.position != destination) {
            currentMarker.position = destination
            work?.record(MapWorkEvent.MARKER_POSITION)
        }
        if (currentMarker.rotation != targetBearing) {
            currentMarker.rotation = targetBearing
            work?.record(MapWorkEvent.MARKER_ROTATION)
        }
        lastPublicationMs = null
        from = destination
        fromBearing = targetBearing
        lastRenderedLatitude = destination.latitude
        lastRenderedLongitude = destination.longitude
        lastRenderedBearing = targetBearing
        if (shouldFollowCamera()) {
            if (existing == null) onInitialPosition(destination, targetBearing)
            else onCameraFrame(destination, targetBearing)
        }
    }

    fun setIcon(icon: BitmapDescriptor?) {
        this.icon = icon
        if (paused) iconDirty = true
        else if (icon != null) marker?.setIcon(icon)
    }

    fun update(
        destination: LatLng,
        bearing: Float,
        speedMps: Float,
        animationDurationMs: Long
    ): MarkerMotionUpdate {
        if (paused) {
            target = destination
            targetBearing = bearing
            return NO_CAMERA_FRAME
        }
        if (marker == null) {
            val currentMarker = markerFactory.create(destination, icon) ?: return NO_CAMERA_FRAME
            marker = currentMarker
            if (currentMarker.rotation != bearing) {
                currentMarker.rotation = bearing
                work?.record(MapWorkEvent.MARKER_ROTATION)
            }
            from = destination
            target = destination
            fromBearing = bearing
            targetBearing = bearing
            lastRenderedLatitude = destination.latitude
            lastRenderedLongitude = destination.longitude
            lastRenderedBearing = bearing
            return if (onInitialPosition(destination, bearing)) {
                CAMERA_FRAME_HANDLED_OR_PENDING
            } else {
                NO_CAMERA_FRAME
            }
        }

        if (target == destination && targetBearing == bearing) {
            return if (shouldFollowCamera() && from != destination &&
                (destination.latitude != lastRenderedLatitude || destination.longitude != lastRenderedLongitude)
            ) CAMERA_FRAME_HANDLED_OR_PENDING else NO_CAMERA_FRAME
        }

        target?.let { previousTarget ->
            if (speedMps < movingSpeedThresholdMps) {
                Location.distanceBetween(
                    previousTarget.latitude,
                    previousTarget.longitude,
                    destination.latitude,
                    destination.longitude,
                    distanceBuffer
                )
                if (!positionController.shouldAnimateMarker(speedMps, distanceBuffer[0])) {
                    return NO_CAMERA_FRAME
                }
            }
        }

        val cameraFramePending = shouldFollowCamera() && frameResolver.willUpdatePosition(
            latitude = destination.latitude,
            longitude = destination.longitude,
            lastRenderedLatitude = lastRenderedLatitude,
            lastRenderedLongitude = lastRenderedLongitude
        )
        from = from ?: destination
        target = destination
        targetBearing = bearing
        animator.cancel()
        animator.duration = animationDurationMs
        animator.start()
        work?.record(MapWorkEvent.MARKER_ANIMATION_START)
        return if (cameraFramePending) CAMERA_FRAME_HANDLED_OR_PENDING else NO_CAMERA_FRAME
    }

    fun release() {
        BestEffortCleanupRunner.run(
            { animator.release() },
            { marker?.remove() },
            {
                marker = null
                iconDirty = false
                icon = null
                from = null
                target = null
                clearRenderedState()
            }
        )?.let { throw it }
    }

    fun detachMap() {
        BestEffortCleanupRunner.run(
            { animator.cancel() },
            { marker?.remove() },
            {
                marker = null
                from = null
                target = null
                clearRenderedState()
            }
        )?.let { throw it }
    }

    private fun clearRenderedState() {
        fromBearing = 0f
        targetBearing = 0f
        lastRenderedBearing = -1f
        lastPublicationMs = null
        lastRenderedLatitude = Double.MAX_VALUE
        lastRenderedLongitude = Double.MAX_VALUE
    }

    private fun renderFrame(fraction: Float) {
        if (paused) return
        val nowMs = elapsedRealtimeMs()
        val finalFrame = fraction >= 1f
        val previousPublication = lastPublicationMs
        if (!finalFrame && previousPublication != null &&
            nowMs - previousPublication < publicationIntervalMs()
        ) return

        val currentMarker = marker ?: return
        val start = from ?: return
        val destination = target ?: return
        frameResolver.resolveInto(
            output = reusableFrame,
            fromLatitude = start.latitude,
            fromLongitude = start.longitude,
            toLatitude = destination.latitude,
            toLongitude = destination.longitude,
            fromBearing = fromBearing,
            toBearing = targetBearing,
            fraction = fraction,
            lastRenderedBearing = lastRenderedBearing,
            lastRenderedLatitude = lastRenderedLatitude,
            lastRenderedLongitude = lastRenderedLongitude
        )

        // Spatial deadbands apply only between frames; the destination must not drift.
        if (finalFrame) {
            reusableFrame.updatePosition = reusableFrame.latitude != lastRenderedLatitude ||
                reusableFrame.longitude != lastRenderedLongitude
            reusableFrame.updateBearing = reusableFrame.bearing != lastRenderedBearing
        }
        if (reusableFrame.updateBearing || reusableFrame.updatePosition) lastPublicationMs = nowMs
        if (reusableFrame.updateBearing) {
            currentMarker.rotation = reusableFrame.bearing
            work?.record(MapWorkEvent.MARKER_ROTATION)
            lastRenderedBearing = reusableFrame.bearing
        }
        if (reusableFrame.updatePosition) {
            val position = LatLng(reusableFrame.latitude, reusableFrame.longitude)
            currentMarker.position = position
            work?.record(MapWorkEvent.MARKER_POSITION)
            lastRenderedLatitude = reusableFrame.latitude
            lastRenderedLongitude = reusableFrame.longitude
            if (shouldFollowCamera()) onCameraFrame(position, reusableFrame.bearing)
        }
    }

    private fun onAnimationEnd() {
        val shouldCommit = animationEndGate.shouldCommitTargetOnEnd()
        if (paused) return
        if (shouldCommit) {
            target?.let { from = it }
            fromBearing = targetBearing
        }
    }

    private fun onAnimationCancel() {
        animationEndGate.onAnimationCancelled()
        if (paused) return
        marker?.let {
            from = it.position
            fromBearing = it.rotation
        }
    }

    private companion object {
        val CAMERA_FRAME_HANDLED_OR_PENDING = MarkerMotionUpdate(true)
        val NO_CAMERA_FRAME = MarkerMotionUpdate(false)
    }
}

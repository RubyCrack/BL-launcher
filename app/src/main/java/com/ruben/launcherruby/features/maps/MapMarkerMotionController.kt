package com.ruben.launcherruby.features.maps

import android.animation.ValueAnimator
import android.location.Location
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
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
    val animationsEnabled: Boolean get() = true
    fun start()
    fun cancel()
    fun release()
}

internal fun interface MapMarkerAnimatorFactory {
    fun create(
        defaultDurationMs: Long,
        onFrame: (Float) -> Unit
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
        onFrame: (Float) -> Unit
    ): MapMarkerAnimator = AndroidMapMarkerAnimator(
        defaultDurationMs = defaultDurationMs,
        onFrame = onFrame
    )
}

private class AndroidMapMarkerAnimator(
    defaultDurationMs: Long,
    private val onFrame: (Float) -> Unit
) : MapMarkerAnimator {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var released = false
    var frameIntervalMs: () -> Long = { ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS }
    private val frame = object : Runnable {
        override fun run() {
            if (!running) return
            onFrame(0f) // The controller resolves progress from its monotonic segment clock.
            if (running) handler.postDelayed(this, frameIntervalMs().coerceAtLeast(ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS))
        }
    }
    override var duration: Long = defaultDurationMs

    override val animationsEnabled: Boolean
        get() = ValueAnimator.areAnimatorsEnabled()

    override fun start() {
        if (running || released) return
        running = true
        handler.post(frame)
    }
    override fun cancel() {
        running = false
        handler.removeCallbacks(frame)
    }

    override fun release() {
        released = true
        cancel()
    }
}

/** Owns car-marker creation, interpolation and animator lifecycle. */
internal class MapMarkerMotionController(
    private val markerFactory: MapMarkerFactory,
    private val positionController: MapPositionController,
    private val shouldFollowCamera: () -> Boolean,
    private val onInitialPosition: (LatLng, Float) -> Boolean,
    private val onCameraFrame: (LatLng, Float, Boolean) -> Unit,
    private val movingSpeedThresholdMps: Float,
    defaultAnimationDurationMs: Long,
    rotationThresholdDegrees: Float = 2f,
    movementThresholdDegrees: Double = 2.7e-6,
    private val publicationIntervalMs: () -> Long = { 50L },
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime,
    animatorFactory: MapMarkerAnimatorFactory = AndroidMapMarkerAnimatorFactory,
    private val work: MapWorkHandle? = null,
    private val thermalLevel: () -> ThermalLevel = { LauncherEventBus.health.value.thermalLevel }
) {
    private val frameResolver = MapMarkerFrameResolver(
        rotationThresholdDegrees = rotationThresholdDegrees,
        movementThresholdDegrees = movementThresholdDegrees
    )
    private val reusableFrame = MapMarkerFrame()
    private val distanceBuffer = FloatArray(1)

    private var animationRunning = false
    private var segmentStartedAtMs = 0L
    private var segmentDurationMs = defaultAnimationDurationMs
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
    private var lastRenderedPosition: LatLng? = null

    private val animator = animatorFactory.create(
        defaultAnimationDurationMs,
        ::renderFrame
    ).also { if (it is AndroidMapMarkerAnimator) it.frameIntervalMs = ::effectivePublicationIntervalMs }

    private fun effectivePublicationIntervalMs(): Long {
        val base = publicationIntervalMs()
        return ThermalRenderBudget.intervalMs(thermalLevel(), base)
            ?: base.coerceAtLeast(ThermalRenderBudget.WARM_FRAME_INTERVAL_MS)
    }

    fun pause() {
        if (paused) return
        paused = true
        animationRunning = false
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
        lastRenderedPosition = destination
        lastRenderedBearing = targetBearing
        if (shouldFollowCamera()) {
            if (existing == null) onInitialPosition(destination, targetBearing)
            else onCameraFrame(destination, targetBearing, true)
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
            lastRenderedPosition = destination
            lastRenderedBearing = bearing
            return if (onInitialPosition(destination, bearing)) {
                CAMERA_FRAME_HANDLED_OR_PENDING
            } else {
                NO_CAMERA_FRAME
            }
        }

        if (target == destination && targetBearing == bearing) {
            return if (shouldFollowCamera() && lastRenderedPosition != destination) {
                CAMERA_FRAME_HANDLED_OR_PENDING
            } else NO_CAMERA_FRAME
        }

        val renderedPosition = checkNotNull(lastRenderedPosition)
        if (destination == renderedPosition && bearing == lastRenderedBearing) {
            animationRunning = false
            animator.cancel()
            target = destination
            targetBearing = bearing
            return NO_CAMERA_FRAME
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
            lastRenderedLatitude = renderedPosition.latitude,
            lastRenderedLongitude = renderedPosition.longitude
        )
        val nowMs = elapsedRealtimeMs()
        if (animationRunning) {
            resolveFrame(nowMs)
            from = LatLng(reusableFrame.latitude, reusableFrame.longitude)
            fromBearing = reusableFrame.bearing
        } else {
            from = renderedPosition
            fromBearing = lastRenderedBearing
        }
        target = destination
        targetBearing = bearing
        segmentStartedAtMs = nowMs
        segmentDurationMs = animationDurationMs.coerceAtLeast(1L)
        if (!animator.animationsEnabled) {
            animationRunning = true
            renderFrame(0f)
        } else if (!animationRunning) {
            animationRunning = true
            animator.duration = segmentDurationMs
            animator.start()
            work?.record(MapWorkEvent.MARKER_ANIMATION_START)
        }
        return if (cameraFramePending) CAMERA_FRAME_HANDLED_OR_PENDING else NO_CAMERA_FRAME
    }

    fun release() {
        animationRunning = false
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
        animationRunning = false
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
        lastRenderedPosition = null
    }

    private fun renderFrame(@Suppress("UNUSED_PARAMETER") animatorFraction: Float) {
        if (paused || !animationRunning) return
        val nowMs = elapsedRealtimeMs()
        val animationsEnabled = animator.animationsEnabled
        val previousPublication = lastPublicationMs
        if (animationsEnabled && previousPublication != null &&
            nowMs - previousPublication < effectivePublicationIntervalMs()
        ) return

        val currentMarker = marker ?: return
        val renderedPosition = lastRenderedPosition ?: return
        val finalFrame = resolveFrame(nowMs) ?: return

        // Deadbands apply between frames; the latest endpoint settles at the next publication.
        if (finalFrame) {
            animationRunning = false
            animator.cancel()
            reusableFrame.updatePosition = reusableFrame.latitude != renderedPosition.latitude ||
                reusableFrame.longitude != renderedPosition.longitude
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
            lastRenderedPosition = position
            if (shouldFollowCamera()) onCameraFrame(position, reusableFrame.bearing, finalFrame)
        }
    }

    private fun resolveFrame(nowMs: Long): Boolean? {
        val start = from ?: return null
        val destination = target ?: return null
        val renderedPosition = lastRenderedPosition ?: return null
        val fraction = if (animator.animationsEnabled) {
            ((nowMs - segmentStartedAtMs).toFloat() / segmentDurationMs).coerceIn(0f, 1f)
        } else 1f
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
            lastRenderedLatitude = renderedPosition.latitude,
            lastRenderedLongitude = renderedPosition.longitude
        )

        if (fraction >= 1f) {
            reusableFrame.latitude = destination.latitude
            reusableFrame.longitude = destination.longitude
        }
        return fraction >= 1f
    }

    private companion object {
        val CAMERA_FRAME_HANDLED_OR_PENDING = MarkerMotionUpdate(true)
        val NO_CAMERA_FRAME = MarkerMotionUpdate(false)
    }
}

package com.ruben.launcherruby.features.maps

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.location.Location
import android.view.animation.LinearInterpolator
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions

/** Owns car-marker creation, interpolation and animator lifecycle. */
internal class MapMarkerMotionController(
    private val mapProvider: () -> GoogleMap?,
    private val positionController: MapPositionController,
    private val shouldFollowCamera: () -> Boolean,
    private val onInitialPosition: (LatLng, Float) -> Unit,
    private val onCameraFrame: (LatLng, Float) -> Unit,
    private val movingSpeedThresholdMps: Float,
    defaultAnimationDurationMs: Long,
    rotationThresholdDegrees: Float = 2f,
    movementThresholdDegrees: Double = 2.7e-6,
    private val minFrameFractionDelta: Float = 0.04f
) {
    private val frameResolver = MapMarkerFrameResolver(
        rotationThresholdDegrees = rotationThresholdDegrees,
        movementThresholdDegrees = movementThresholdDegrees
    )
    private val reusableFrame = MapMarkerFrame()
    private val animationEndGate = MapMarkerAnimationEndGate()
    private val distanceBuffer = FloatArray(1)

    private var marker: Marker? = null
    private var icon: BitmapDescriptor? = null
    private var from: LatLng? = null
    private var target: LatLng? = null
    private var fromBearing = 0f
    private var targetBearing = 0f
    private var lastFraction = 0f
    private var lastRenderedBearing = -1f
    private var lastRenderedLatitude = Double.MAX_VALUE
    private var lastRenderedLongitude = Double.MAX_VALUE

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = defaultAnimationDurationMs
        interpolator = LinearInterpolator()
        addUpdateListener { valueAnimator -> renderFrame(valueAnimator.animatedFraction) }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (animationEndGate.shouldCommitTargetOnEnd()) {
                    target?.let { from = it }
                    fromBearing = targetBearing
                }
                lastFraction = 0f
            }

            override fun onAnimationCancel(animation: Animator) {
                animationEndGate.onAnimationCancelled()
                marker?.let {
                    from = it.position
                    fromBearing = it.rotation
                }
                lastFraction = 0f
            }
        })
    }

    fun setIcon(icon: BitmapDescriptor?) {
        this.icon = icon
        if (icon != null) marker?.setIcon(icon)
    }

    fun update(
        destination: LatLng,
        bearing: Float,
        speedMps: Float,
        animationDurationMs: Long
    ): Boolean {
        val map = mapProvider() ?: return false
        if (marker == null) {
            val options = MarkerOptions()
                .position(destination)
                .anchor(0.5f, 0.5f)
                .flat(true)
                .zIndex(50f)
            icon?.let(options::icon)
            marker = map.addMarker(options)
            from = destination
            target = destination
            fromBearing = bearing
            lastFraction = 0f
            lastRenderedLatitude = destination.latitude
            lastRenderedLongitude = destination.longitude
            onInitialPosition(destination, bearing)
            return true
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
                    val pendingTarget = target ?: return false
                    return animator.isRunning && shouldFollowCamera() &&
                        frameResolver.willUpdatePosition(
                            pendingTarget.latitude,
                            pendingTarget.longitude,
                            lastRenderedLatitude,
                            lastRenderedLongitude
                        )
                }
            }
        }

        from = from ?: destination
        target = destination
        targetBearing = bearing
        lastFraction = 0f
        val cameraFramePending = shouldFollowCamera() && frameResolver.willUpdatePosition(
            destination.latitude,
            destination.longitude,
            lastRenderedLatitude,
            lastRenderedLongitude
        )

        animator.cancel()
        animator.duration = animationDurationMs
        animator.start()
        return cameraFramePending
    }

    fun release() {
        animator.removeAllUpdateListeners()
        animator.removeAllListeners()
        animator.cancel()
        marker = null
        icon = null
        from = null
        target = null
    }

    private fun renderFrame(fraction: Float) {
        if (!frameResolver.shouldRenderFraction(lastFraction, fraction, minFrameFractionDelta)) return
        lastFraction = fraction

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

        if (reusableFrame.updateBearing) {
            currentMarker.rotation = reusableFrame.bearing
            lastRenderedBearing = reusableFrame.bearing
        }
        if (reusableFrame.updatePosition) {
            val position = LatLng(reusableFrame.latitude, reusableFrame.longitude)
            currentMarker.position = position
            lastRenderedLatitude = reusableFrame.latitude
            lastRenderedLongitude = reusableFrame.longitude
            if (shouldFollowCamera()) onCameraFrame(position, reusableFrame.bearing)
        }
    }
}

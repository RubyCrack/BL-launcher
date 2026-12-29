package com.ruben.launcherruby.features.maps

import android.animation.ValueAnimator
import android.location.Location
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkEvent
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkHandle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.maps.CameraUpdate
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

internal class MapAttachmentGate<T : Any> {
    private var attached = WeakReference<T>(null)

    fun attach(candidate: T): Boolean {
        if (current() != null) return false
        attached = WeakReference(candidate)
        return true
    }

    fun detach(candidate: T): Boolean {
        if (current() !== candidate) return false
        attached.clear()
        return true
    }

    fun current(): T? = attached.get()

    fun clear() = attached.clear()
}

/** Owns the GPS-to-marker-and-camera runtime independently from the map surface. */
internal class MapCameraController(
    onAutoCenterPausedChanged: (Boolean) -> Unit,
    private val uiHandler: Handler = Handler(Looper.getMainLooper()),
    private val work: MapWorkHandle? = null
) {
    private companion object {
        private const val UMBRAL_CAM_MOVIMIENTO_M = 2.0f
        private const val UMBRAL_CAM_MOVIMIENTO_CALMADO_M = 6.0f
        private const val MARKER_STATIONARY_DEADBAND_M = 2.0f
        private const val UMBRAL_CAM_ROTACION_GRADOS = 5.0f
        private const val CAMERA_FOLLOW_MIN_FRAME_MS = 250L
        private const val CAMERA_FOLLOW_MIN_FRAME_CALMADO_MS = 500L
        private const val CAMERA_ANIMATE_MIN_MS = 250
        private const val CAMERA_ANIMATE_MAX_MS = 1_500
        private const val MARKER_MIN_FRAME_MS = 50L
        private const val MARKER_MIN_FRAME_CALMADO_MS = 200L
        private const val CAMERA_SMOOTH_MIN_SPEED_MPS = 1.0f
        private const val DURACION_INTERP_MS = 950L
        private const val MPS_TO_KMH = 3.6f
        private const val LOCATION_ACCURACY_MAX_M = 80f
    }

    private data class GpsSnapshot(
        val lat: Double,
        val lng: Double,
        val tieneBearing: Boolean,
        val bearingGps: Float,
        val speedMps: Float,
        val stationaryRadiusM: Float,
        val ahoraMs: Long,
        val isReal: Boolean
    )

    // Construction can happen while Home is STARTED or reverse already hides the map.
    private var paused = true
    private var pendingInitialPosition: LatLng? = null
    private var pendingApproximatePosition: LatLng? = null
    private var autoCenterDeadlineMs: Long? = null
    private val released = AtomicBoolean(false)
    private val mapAttachment = MapAttachmentGate<GoogleMap>()
    private var miUbicacion: LatLng? = null
    private var locationFresh = false
    private var markerNeedsRemoval = false
    private var ultimoBearing = 0f
    private var ultimaCamaraPosicion: LatLng? = null
    private var ultimoCamaraBearing = -1f
    private var cameraMoveRevision = 0L
    private var ultimoBearingEsFiable = false
    private var ultimaVelocidadMps = 0f
    private var camaraCalmadaPorTemperatura = false
    private val distBuffer = FloatArray(1)

    private val positionController = MapPositionController(
        maxAccuracyM = LOCATION_ACCURACY_MAX_M,
        movingSpeedThresholdMps = CAMERA_SMOOTH_MIN_SPEED_MPS,
        stationaryMarkerDeadbandM = MARKER_STATIONARY_DEADBAND_M,
        cameraMovementThresholdM = UMBRAL_CAM_MOVIMIENTO_M,
        calmCameraMovementThresholdM = UMBRAL_CAM_MOVIMIENTO_CALMADO_M,
        cameraBearingThresholdDegrees = UMBRAL_CAM_ROTACION_GRADOS,
        cameraFrameIntervalMs = CAMERA_FOLLOW_MIN_FRAME_MS,
        calmCameraFrameIntervalMs = CAMERA_FOLLOW_MIN_FRAME_CALMADO_MS,
        minAnimationDurationMs = 100L,
        maxAnimationDurationMs = 2_000L,
        defaultAnimationDurationMs = DURACION_INTERP_MS
    )
    private val cameraPolicy = MapCameraPolicy()
    private var autoZoomStabilizer = MapAutoZoomStabilizer(cameraPolicy)
    var dynamicZoomEnabled = true
        private set
    private var currentCameraProfile = cameraPolicy.resolve(0f)
    private val cameraProfileUpdateGate = MapCameraProfileUpdateGate()
    private val cameraDiagnostics = MapCameraDiagnostics(
        isAcceptingEvents = { CanBusDiagnosticLogger.isAcceptingEvents },
        log = { message -> CanBusDiagnosticLogger.log(message) }
    )
    private val headingReliabilityLatch = MapHeadingReliabilityLatch()
    private val autoCenterCoordinator = MapAutoCenterCoordinator(
        onPausedChanged = {
            work?.update(autoCenterPaused = it)
            onAutoCenterPausedChanged(it)
        },
        onTransition = cameraDiagnostics::autoCenterTransition
    )
    private val autoCenterResumeRunnable = Runnable(::resumeAutoCenterAtDeadline)
    private val markerMotionController = MapMarkerMotionController(
        markerFactory = GoogleMapMarkerFactory(::currentMap),
        positionController = positionController,
        shouldFollowCamera = { !paused && !isAutoCenterPaused() },
        onInitialPosition = { position, bearing -> actualizarCamaraEnVivo(position, bearing) },
        onCameraFrame = { position, bearing, settled ->
            if (settled && ultimaCamaraPosicion != position) {
                moverCamaraSiNecesario(position, bearing, settled)
            }
        },
        movingSpeedThresholdMps = CAMERA_SMOOTH_MIN_SPEED_MPS,
        defaultAnimationDurationMs = DURACION_INTERP_MS,
        publicationIntervalMs = {
            if (camaraCalmadaPorTemperatura) MARKER_MIN_FRAME_CALMADO_MS else MARKER_MIN_FRAME_MS
        },
        work = work
    ).also { it.pause() }
    private val gpsUpdateCoordinator = MapGpsUpdateCoordinator<GpsSnapshot>(
        schedule = uiHandler::post,
        deliver = { snapshot ->
            val stationaryRadiusM = if (locationFresh) snapshot.stationaryRadiusM else 0f
            if (snapshot.isReal) {
                locationFresh = true
                pendingApproximatePosition = null
            }
            procesarTickGpsEnMain(
                snapshot.lat,
                snapshot.lng,
                snapshot.tieneBearing,
                snapshot.bearingGps,
                snapshot.speedMps,
                stationaryRadiusM,
                snapshot.ahoraMs
            )
        }
    )

    fun attachMap(map: GoogleMap, fallbackPosition: LatLng) {
        if (released.get()) return
        if (!mapAttachment.attach(map)) return
        markerMotionController.detachMap()
        if (paused) {
            pendingInitialPosition = fallbackPosition
        } else {
            val position = miUbicacion
            if (position != null && locationFresh) {
                resumeAutoCenter()
                val revisionBeforeSeed = cameraMoveRevision
                markerMotionController.update(
                    position,
                    ultimoBearing,
                    ultimaVelocidadMps,
                    positionController.animationDurationMs
                )
                if (cameraMoveRevision == revisionBeforeSeed) {
                    actualizarCamaraEnVivo(position, ultimoBearing)
                }
            } else {
                val approx = pendingApproximatePosition?.takeUnless { isAutoCenterPaused() }
                pendingApproximatePosition = null
                centerOnFallback(approx ?: position ?: fallbackPosition, 0f)
            }
        }
    }

    fun detachMap(map: GoogleMap) {
        val current = currentMap()
        if (!mapAttachment.detach(map)) {
            if (current === map) runCatching { map.stopAnimation() }
            return
        }
        BestEffortCleanupRunner.run(
            { if (current === map) map.stopAnimation() },
            markerMotionController::detachMap,
            {
                pendingInitialPosition = null
                ultimaCamaraPosicion = null
                ultimoCamaraBearing = -1f
            }
        )?.let { failure ->
            if (failure !is RuntimeException) throw failure
            MapDiagnostics.markError("Map detach: ${failure.javaClass.simpleName}")
        }
    }

    fun pause() {
        if (released.get() || paused) return
        paused = true
        BestEffortCleanupRunner.run(
            { currentMap()?.stopAnimation() },
            positionController::reset,
            headingReliabilityLatch::reset,
            {
                ultimoBearingEsFiable = false
                ultimaVelocidadMps = 0f
                autoZoomStabilizer = MapAutoZoomStabilizer(cameraPolicy)
                currentCameraProfile = if (dynamicZoomEnabled) {
                    cameraPolicy.resolve(0f)
                } else {
                    cameraPolicy.fixedProfile()
                }
            },
            { uiHandler.removeCallbacks(autoCenterResumeRunnable) },
            markerMotionController::pause
        )?.let { failure ->
            if (failure !is RuntimeException) throw failure
            MapDiagnostics.markError("Map pause: ${failure.javaClass.simpleName}")
        }
    }

    fun resume() {
        if (released.get() || !paused) return
        positionController.reset()
        if (markerNeedsRemoval) {
            markerMotionController.detachMap()
            markerNeedsRemoval = false
        }
        // A map may have been attached while hidden. Seed it before allowing publications.
        miUbicacion?.takeIf { locationFresh }?.let { position ->
            markerMotionController.update(position, ultimoBearing, ultimaVelocidadMps, positionController.animationDurationMs)
        }
        paused = false
        ultimaCamaraPosicion = null
        ultimoCamaraBearing = -1f
        val revisionBeforeResume = cameraMoveRevision
        markerMotionController.resume()
        if (cameraMoveRevision == revisionBeforeResume) {
            val position = miUbicacion
            if (position != null && locationFresh) actualizarCamaraEnVivo(position, ultimoBearing)
            else {
                val approx = pendingApproximatePosition?.takeUnless { isAutoCenterPaused() }
                if (currentMap() != null) {
                    (approx ?: position ?: pendingInitialPosition)?.let { centerOnFallback(it, 0f) }
                }
            }
        }
        if (currentMap() != null) {
            pendingInitialPosition = null
            pendingApproximatePosition = null
        }
        if (cameraMoveRevision != revisionBeforeResume) {
            ultimaCamaraPosicion = miUbicacion
            ultimoCamaraBearing = ultimoBearing
            cameraProfileUpdateGate.recordApplied(currentCameraProfile)
            positionController.recordCameraFollowFrame(SystemClock.elapsedRealtime())
        }
        val nowMs = SystemClock.elapsedRealtime()
        if (autoCenterCoordinator.isPaused(nowMs)) {
            autoCenterDeadlineMs?.let { deadline ->
                uiHandler.postDelayed(autoCenterResumeRunnable, (deadline - nowMs).coerceAtLeast(0L))
            }
        }
    }

    fun updateLocation(location: Location, isReal: Boolean = true) {
        if (released.get()) return
        work?.record(MapWorkEvent.LOCATION_INPUT)
        if (!GeoMath.isValidCoordinate(location.latitude, location.longitude)) return
        if (!positionController.acceptsLocation(location.hasAccuracy(), location.accuracy)) {
            if (isReal) expireLocation()
            return
        }
        if (!isReal && !locationFresh) return

        gpsUpdateCoordinator.submit(
            GpsSnapshot(
                lat = location.latitude,
                lng = location.longitude,
                tieneBearing = location.hasBearing() && location.speed > 0.5f,
                bearingGps = location.bearing,
                speedMps = if (location.hasSpeed()) location.speed else 0f,
                stationaryRadiusM = if (isReal && location.hasSpeed() && location.speed >= 0f &&
                    location.speed < CAMERA_SMOOTH_MIN_SPEED_MPS && location.hasAccuracy()
                ) location.accuracy.coerceAtMost(UMBRAL_CAM_MOVIMIENTO_CALMADO_M) else 0f,
                // All time deltas use the monotonic clock; wall time can jump after boot.
                ahoraMs = SystemClock.elapsedRealtime(),
                isReal = isReal
            )
        )
    }

    fun expireLocation() {
        if (released.get()) return
        val wasFresh = locationFresh
        locationFresh = false
        gpsUpdateCoordinator.clearPending()
        if (!wasFresh) return
        markerNeedsRemoval = true
        if (!paused) {
            markerNeedsRemoval = false
            BestEffortCleanupRunner.run(
                { currentMap()?.stopAnimation() },
                markerMotionController::detachMap
            )?.let { failure ->
                if (failure !is RuntimeException) throw failure
                MapDiagnostics.markError("Map location expiry: ${failure.javaClass.simpleName}")
            }
        }
    }

    fun centerOnApproximateLocation(location: Location) {
        if (!GeoMath.isValidCoordinate(location.latitude, location.longitude)) return
        if (released.get() || locationFresh || isAutoCenterPaused()) return
        val target = LatLng(location.latitude, location.longitude)
        val map = currentMap()
        if (paused || map == null) {
            pendingApproximatePosition = target
            return
        }
        pendingApproximatePosition = null
        map.moveCamera(CameraUpdateFactory.newLatLng(target))
        work?.record(MapWorkEvent.CAMERA_CENTER)
    }

    fun setCarIcon(icon: BitmapDescriptor?) {
        if (!released.get()) markerMotionController.setIcon(icon)
    }

    fun setDynamicZoomEnabled(enabled: Boolean) {
        if (released.get() || dynamicZoomEnabled == enabled) return
        dynamicZoomEnabled = enabled
        autoZoomStabilizer = MapAutoZoomStabilizer(cameraPolicy)
        currentCameraProfile = if (enabled) {
            autoZoomStabilizer.resolve(ultimaVelocidadMps * MPS_TO_KMH, SystemClock.elapsedRealtime())
        } else cameraPolicy.fixedProfile()
        // Hidden maps keep the profile for resume; gestures retain control until recenter.
        if (!paused && locationFresh) miUbicacion?.let { position ->
            if (actualizarCamaraEnVivo(position, ultimoBearing, currentCameraProfile)) {
                cameraProfileUpdateGate.recordApplied(currentCameraProfile)
                cameraDiagnostics.cameraProfileChanged(currentCameraProfile)
            }
        }
    }

    fun setCalmMode(calm: Boolean) {
        if (!released.get()) {
            camaraCalmadaPorTemperatura = calm
            work?.update(calm = calm)
        }
    }

    fun centerOnCurrentLocation() {
        if (released.get()) return
        uiHandler.post {
            if (released.get() || paused) return@post
            resumeAutoCenter()
            miUbicacion?.let { actualizarCamaraEnVivo(it, ultimoBearing) }
        }
    }

    fun zoomIn() {
        if (!released.get() && !paused) zoomManually(CameraUpdateFactory.zoomIn())
    }

    fun zoomOut() {
        if (!released.get() && !paused) zoomManually(CameraUpdateFactory.zoomOut())
    }

    fun pauseAutoCenter(nowMs: Long) {
        if (released.get()) return
        val deadlineMs = autoCenterCoordinator.pause(nowMs) ?: return
        autoCenterDeadlineMs = deadlineMs
        uiHandler.removeCallbacks(autoCenterResumeRunnable)
        if (!paused) uiHandler.postDelayed(autoCenterResumeRunnable, (deadlineMs - nowMs).coerceAtLeast(0L))
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        MapCameraReleaseCleanup.run(
            removeAutoCenterCallback = { uiHandler.removeCallbacks(autoCenterResumeRunnable) },
            releaseAutoCenter = { autoCenterCoordinator.release() },
            releaseMarkerMotion = { markerMotionController.release() },
            resetHeadingReliability = { headingReliabilityLatch.reset() },
            releaseGpsUpdates = { gpsUpdateCoordinator.release() },
            removeHandlerCallbacks = { uiHandler.removeCallbacksAndMessages(null) },
            clearMapAttachment = {
                try { currentMap()?.stopAnimation() } finally { mapAttachment.clear() }
            },
            clearCameraState = {
                pendingApproximatePosition = null
                miUbicacion = null
                ultimaCamaraPosicion = null
                ultimoCamaraBearing = -1f
                ultimaVelocidadMps = 0f
            }
        )?.let { throw it }
    }

    private fun procesarTickGpsEnMain(
        nuevoLat: Double,
        nuevoLng: Double,
        tieneBearing: Boolean,
        bearingGps: Float,
        velocidadGps: Float,
        stationaryRadiusM: Float,
        ahoraMs: Long
    ) {
        val gpsSpeedKmh = velocidadGps * MPS_TO_KMH
        val distanciaInferida = calcularDistanciaDesdeUltimaPosicion(nuevoLat, nuevoLng)
        // Compare with the last displayed fix so slow displacement accumulates beyond GPS noise.
        val anchor = miUbicacion?.takeIf { distanciaInferida < stationaryRadiusM }
        positionController.resolveTick(ahoraMs, velocidadGps, if (anchor == null) distanciaInferida else 0f)
        ultimaVelocidadMps = positionController.effectiveSpeedMps

        val heading = headingReliabilityLatch.update(
            speedMps = ultimaVelocidadMps,
            bearing = bearingGps.takeIf { tieneBearing }
        )
        ultimoBearing = heading.bearing
        ultimoBearingEsFiable = heading.isReliable

        val nuevaPosicion = anchor ?: LatLng(nuevoLat, nuevoLng)
        miUbicacion = nuevaPosicion
        val profile = if (dynamicZoomEnabled) {
            autoZoomStabilizer.resolve(ultimaVelocidadMps * MPS_TO_KMH, ahoraMs)
        } else cameraPolicy.fixedProfile()
        currentCameraProfile = profile
        val revisionBeforeLocationUpdate = cameraMoveRevision
        markerMotionController.update(
            destination = nuevaPosicion,
            bearing = ultimoBearing,
            speedMps = ultimaVelocidadMps,
            animationDurationMs = positionController.animationDurationMs
        )
        if (paused) return
        if (cameraMoveRevision == revisionBeforeLocationUpdate) {
            moverCamaraSiNecesario(nuevaPosicion, ultimoBearing)
        } else {
            ultimaCamaraPosicion = nuevaPosicion
            ultimoCamaraBearing = ultimoBearing
            positionController.recordCameraFollowFrame(ahoraMs)
        }
        val profileUpdate = cameraProfileUpdateGate.resolve(
            profile = profile,
            cameraFrameHandledOrPending = cameraMoveRevision != revisionBeforeLocationUpdate
        )
        if (profileUpdate == MapCameraProfileUpdateDecision.CAMERA_FRAME_HANDLES_CHANGE) {
            cameraDiagnostics.cameraProfileChanged(profile, gpsSpeedKmh, ultimaVelocidadMps * MPS_TO_KMH)
        }
        if (profileUpdate == MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE) {
            val revisionBeforeForcedUpdate = cameraMoveRevision
            actualizarCamaraEnVivo(
                nuevaPosicion,
                ultimoBearing,
                profile,
                animateDurationMs = cameraAnimateDurationMs()
            )
            if (cameraMoveRevision != revisionBeforeForcedUpdate) {
                cameraProfileUpdateGate.recordApplied(profile)
                cameraDiagnostics.cameraProfileChanged(profile, gpsSpeedKmh, ultimaVelocidadMps * MPS_TO_KMH)
                ultimaCamaraPosicion = nuevaPosicion
                ultimoCamaraBearing = ultimoBearing
                positionController.recordCameraFollowFrame(ahoraMs)
            }
        }
    }

    private fun calcularDistanciaDesdeUltimaPosicion(nuevoLat: Double, nuevoLng: Double): Float {
        val posicionAnterior = miUbicacion ?: return 0f
        Location.distanceBetween(
            posicionAnterior.latitude,
            posicionAnterior.longitude,
            nuevoLat,
            nuevoLng,
            distBuffer
        )
        return distBuffer[0]
    }

    private fun moverCamaraSiNecesario(posicion: LatLng, bearing: Float, settled: Boolean = false) {
        if (released.get() || paused || isAutoCenterPaused()) return

        if (ultimaVelocidadMps >= CAMERA_SMOOTH_MIN_SPEED_MPS) {
            val now = SystemClock.elapsedRealtime()
            if (
                !settled && !positionController.shouldFollowMovingCamera(
                    now,
                    camaraCalmadaPorTemperatura,
                    hasPreviousPosition = ultimaCamaraPosicion != null
                )
            ) return
            if (settled) positionController.recordCameraFollowFrame(now)
            val animateMs = if (settled) null else cameraAnimateDurationMs()
            ultimaCamaraPosicion = posicion
            ultimoCamaraBearing = bearing
            actualizarCamaraEnVivo(
                posicion,
                bearing,
                currentCameraProfile,
                MapWorkEvent.CAMERA_FOLLOW,
                animateDurationMs = animateMs
            )
            return
        }

        val previousPosition = ultimaCamaraPosicion
        val shouldMove = previousPosition == null || positionController.shouldMoveStationaryCamera(
            distanceM = distanciaLatLng(posicion, previousPosition),
            bearingDeltaDegrees = abs(GeoMath.shortestAngleDelta(ultimoCamaraBearing, bearing)),
            calm = camaraCalmadaPorTemperatura
        )
        if (!shouldMove) return

        ultimaCamaraPosicion = posicion
        ultimoCamaraBearing = bearing
        actualizarCamaraEnVivo(posicion, bearing, currentCameraProfile, MapWorkEvent.CAMERA_FOLLOW)
    }

    private fun actualizarCamaraEnVivo(posicion: LatLng, bearing: Float): Boolean =
        actualizarCamaraEnVivo(
            posicion = posicion,
            bearing = bearing,
            profile = currentCameraProfile,
            reason = MapWorkEvent.CAMERA_CENTER
        )

    private fun actualizarCamaraEnVivo(
        posicion: LatLng,
        bearing: Float,
        profile: MapCameraProfile,
        reason: MapWorkEvent = MapWorkEvent.CAMERA_PROFILE,
        animateDurationMs: Int? = null
    ): Boolean {
        if (released.get() || paused) return false
        if (isAutoCenterPaused()) return false

        val target = if (profile.usesDirectionalFollow && ultimoBearingEsFiable) {
            val projected = cameraPolicy.project(
                position = GeoCoordinate(posicion.latitude, posicion.longitude),
                bearingDegrees = bearing,
                distanceM = profile.forwardDistanceM
            )
            LatLng(projected.latitude, projected.longitude)
        } else {
            posicion
        }

        val camara = CameraPosition.Builder()
            .target(target)
            .zoom(profile.zoom)
            .bearing(bearing)
            .tilt(profile.tiltDegrees)
            .build()
        val map = currentMap() ?: return false
        val update = CameraUpdateFactory.newCameraPosition(camara)
        if (animateDurationMs != null && ValueAnimator.areAnimatorsEnabled()) {
            map.animateCamera(update, animateDurationMs, null)
        } else {
            map.moveCamera(update)
        }
        work?.record(reason)
        cameraMoveRevision++
        return true
    }

    private fun centerOnFallback(position: LatLng, bearing: Float) {
        resumeAutoCenter()
        actualizarCamaraEnVivo(position, bearing)
    }

    private fun zoomManually(cameraUpdate: CameraUpdate) {
        if (released.get()) return
        uiHandler.post {
            if (released.get() || paused) return@post
            pauseAutoCenter(SystemClock.elapsedRealtime())
            currentMap()?.let { map ->
                map.moveCamera(cameraUpdate)
                work?.record(MapWorkEvent.CAMERA_MANUAL)
            }
        }
    }

    private fun isAutoCenterPaused(): Boolean =
        autoCenterCoordinator.isPaused(SystemClock.elapsedRealtime())

    private fun resumeAutoCenter() {
        autoCenterDeadlineMs = null
        uiHandler.removeCallbacks(autoCenterResumeRunnable)
        autoCenterCoordinator.resume()
    }

    private fun resumeAutoCenterAtDeadline() {
        if (released.get() || paused) return
        if (isAutoCenterPaused()) return
        autoCenterDeadlineMs = null
        if (locationFresh) miUbicacion?.let { actualizarCamaraEnVivo(it, ultimoBearing) }
    }

    private fun cameraAnimateDurationMs(): Int =
        positionController.animationDurationMs.toInt().coerceIn(CAMERA_ANIMATE_MIN_MS, CAMERA_ANIMATE_MAX_MS)

    private fun currentMap(): GoogleMap? = mapAttachment.current()

    private fun distanciaLatLng(p1: LatLng, p2: LatLng): Float {
        Location.distanceBetween(
            p1.latitude,
            p1.longitude,
            p2.latitude,
            p2.longitude,
            distBuffer
        )
        return distBuffer[0]
    }
}

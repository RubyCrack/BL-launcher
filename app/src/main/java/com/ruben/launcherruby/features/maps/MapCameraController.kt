package com.ruben.launcherruby.features.maps

import android.location.Location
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
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

internal data class MapProcessedFix(
    val location: Location,
    val latitude: Double,
    val longitude: Double,
    val bearingDegrees: Float?,
    val speedKmh: Float
)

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
    private val onProcessedFix: (MapProcessedFix) -> Unit,
    onAutoCenterPausedChanged: (Boolean) -> Unit,
    private val canFollowCamera: () -> Boolean,
    private val uiHandler: Handler = Handler(Looper.getMainLooper())
) {
    private companion object {
        private const val UMBRAL_CAM_MOVIMIENTO_M = 2.0f
        private const val UMBRAL_CAM_MOVIMIENTO_CALMADO_M = 6.0f
        private const val MARKER_STATIONARY_DEADBAND_M = 2.0f
        private const val UMBRAL_CAM_ROTACION_GRADOS = 5.0f
        private const val CAMERA_FOLLOW_MIN_FRAME_MS = 50L
        private const val CAMERA_FOLLOW_MIN_FRAME_CALMADO_MS = 200L
        private const val CAMERA_SMOOTH_MIN_SPEED_MPS = 1.0f
        private const val DURACION_INTERP_MS = 950L
        private const val GPS_DIAGNOSTIC_MIN_INTERVAL_MS = 5_000L
        private const val MPS_TO_KMH = 3.6f
        private const val LOCATION_ACCURACY_MAX_M = 80f
    }

    private data class GpsSnapshot(
        val location: Location,
        val lat: Double,
        val lng: Double,
        val tieneBearing: Boolean,
        val bearingGps: Float,
        val ahoraMs: Long
    )

    private val released = AtomicBoolean(false)
    private val mapAttachment = MapAttachmentGate<GoogleMap>()
    private var miUbicacion: LatLng? = null
    private var ultimoBearing = 0f
    private var ultimaCamaraPosicion: LatLng? = null
    private var ultimoCamaraBearing = -1f
    private var cameraMoveRevision = 0L
    private var ultimoBearingEsFiable = false
    private var ultimaVelocidadMps = 0f
    private var ultimoGpsDiagnosticLogMs = 0L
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
    private val cameraProfileUpdateGate = MapCameraProfileUpdateGate()
    private val cameraDiagnostics = MapCameraDiagnostics(
        isAcceptingEvents = { CanBusDiagnosticLogger.isAcceptingEvents },
        log = { message -> CanBusDiagnosticLogger.log(message) }
    )
    private val headingReliabilityLatch = MapHeadingReliabilityLatch()
    private val autoCenterCoordinator = MapAutoCenterCoordinator(
        onPausedChanged = onAutoCenterPausedChanged,
        onTransition = cameraDiagnostics::autoCenterTransition
    )
    private val autoCenterResumeRunnable = Runnable(::resumeAutoCenterAtDeadline)
    private val markerMotionController = MapMarkerMotionController(
        markerFactory = GoogleMapMarkerFactory(::currentMap),
        positionController = positionController,
        shouldFollowCamera = { canFollowCamera() && !isAutoCenterPaused() },
        onInitialPosition = ::actualizarCamaraEnVivo,
        onCameraFrame = ::moverCamaraSiNecesario,
        movingSpeedThresholdMps = CAMERA_SMOOTH_MIN_SPEED_MPS,
        defaultAnimationDurationMs = DURACION_INTERP_MS
    )
    private val gpsUpdateCoordinator = MapGpsUpdateCoordinator<GpsSnapshot>(
        schedule = uiHandler::post,
        deliver = { snapshot ->
            if (!released.get()) {
                procesarTickGpsEnMain(
                    snapshot.location,
                    snapshot.lat,
                    snapshot.lng,
                    snapshot.tieneBearing,
                    snapshot.bearingGps,
                    snapshot.ahoraMs
                )
            }
        }
    )

    fun attachMap(map: GoogleMap, fallbackPosition: LatLng) {
        if (released.get()) return
        if (!mapAttachment.attach(map)) return
        markerMotionController.detachMap()
        miUbicacion?.let(::centrarCamaraInicial) ?: centrarCamaraInicial(fallbackPosition, 0f)
    }

    fun detachMap(map: GoogleMap) {
        if (!mapAttachment.detach(map)) return
        markerMotionController.detachMap()
        ultimaCamaraPosicion = null
        ultimoCamaraBearing = -1f
    }

    fun updateLocation(location: Location) {
        if (released.get()) return
        if (!positionController.acceptsLocation(location.hasAccuracy(), location.accuracy)) return

        gpsUpdateCoordinator.submit(
            GpsSnapshot(
                location = Location(location),
                lat = location.latitude,
                lng = location.longitude,
                tieneBearing = location.hasBearing() && location.speed > 0.5f,
                bearingGps = location.bearing,
                // All time deltas use the monotonic clock; wall time can jump after boot.
                ahoraMs = SystemClock.elapsedRealtime()
            )
        )
    }

    fun setCarIcon(icon: BitmapDescriptor?) {
        if (!released.get()) markerMotionController.setIcon(icon)
    }

    fun setCalmMode(calm: Boolean) {
        if (!released.get()) camaraCalmadaPorTemperatura = calm
    }

    fun centerOnCurrentLocation() {
        if (released.get()) return
        uiHandler.post {
            if (released.get()) return@post
            resumeAutoCenter()
            miUbicacion?.let { actualizarCamaraEnVivo(it, ultimoBearing) }
        }
    }

    fun zoomIn() = zoomManually(CameraUpdateFactory.zoomIn())

    fun zoomOut() = zoomManually(CameraUpdateFactory.zoomOut())

    fun pauseAutoCenter(nowMs: Long) {
        if (released.get()) return
        val deadlineMs = autoCenterCoordinator.pause(nowMs) ?: return
        uiHandler.removeCallbacks(autoCenterResumeRunnable)
        uiHandler.postDelayed(autoCenterResumeRunnable, (deadlineMs - nowMs).coerceAtLeast(0L))
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        uiHandler.removeCallbacks(autoCenterResumeRunnable)
        autoCenterCoordinator.release()
        markerMotionController.release()
        headingReliabilityLatch.reset()
        gpsUpdateCoordinator.release()
        uiHandler.removeCallbacksAndMessages(null)
        mapAttachment.clear()
        miUbicacion = null
        ultimaCamaraPosicion = null
        ultimoCamaraBearing = -1f
        ultimaVelocidadMps = 0f
        ultimoGpsDiagnosticLogMs = 0L
    }

    private fun procesarTickGpsEnMain(
        location: Location,
        nuevoLat: Double,
        nuevoLng: Double,
        tieneBearing: Boolean,
        bearingGps: Float,
        ahoraMs: Long
    ) {
        val velocidadGps = if (location.hasSpeed()) location.speed else 0f
        val distanciaInferida = calcularDistanciaDesdeUltimaPosicion(nuevoLat, nuevoLng)
        positionController.resolveTick(ahoraMs, velocidadGps, distanciaInferida)
        ultimaVelocidadMps = positionController.effectiveSpeedMps
        registrarMuestraGpsDiagnostic(location, nuevoLat, nuevoLng, tieneBearing, bearingGps, ahoraMs)

        val heading = headingReliabilityLatch.update(
            speedMps = ultimaVelocidadMps,
            bearing = bearingGps.takeIf { tieneBearing }
        )
        ultimoBearing = heading.bearing
        ultimoBearingEsFiable = heading.isReliable

        val nuevaPosicion = LatLng(nuevoLat, nuevoLng)
        miUbicacion = nuevaPosicion
        val profile = cameraPolicy.resolve(ultimaVelocidadMps * MPS_TO_KMH)
        val markerUpdate = markerMotionController.update(
            destination = nuevaPosicion,
            bearing = ultimoBearing,
            speedMps = ultimaVelocidadMps,
            animationDurationMs = positionController.animationDurationMs
        )
        val profileUpdate = cameraProfileUpdateGate.resolve(
            profile = profile,
            cameraFrameHandledOrPending = markerUpdate.cameraFrameHandledOrPending
        )
        if (profileUpdate == MapCameraProfileUpdateDecision.CAMERA_FRAME_HANDLES_CHANGE) {
            cameraDiagnostics.cameraProfileChanged(profile)
        }
        if (
            profileUpdate == MapCameraProfileUpdateDecision.FORCE_CAMERA_UPDATE &&
            canFollowCamera()
        ) {
            val revisionBeforeForcedUpdate = cameraMoveRevision
            actualizarCamaraEnVivo(nuevaPosicion, ultimoBearing, profile)
            if (cameraMoveRevision != revisionBeforeForcedUpdate) {
                cameraProfileUpdateGate.recordApplied(profile)
                cameraDiagnostics.cameraProfileChanged(profile)
                ultimaCamaraPosicion = nuevaPosicion
                ultimoCamaraBearing = ultimoBearing
                positionController.recordCameraFollowFrame(ahoraMs)
            }
        }

        onProcessedFix(
            MapProcessedFix(
                location = Location(location),
                latitude = nuevoLat,
                longitude = nuevoLng,
                bearingDegrees = bearingGps.takeIf { tieneBearing },
                speedKmh = ultimaVelocidadMps * MPS_TO_KMH
            )
        )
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

    private fun moverCamaraSiNecesario(posicion: LatLng, bearing: Float) {
        if (isAutoCenterPaused()) return

        if (ultimaVelocidadMps >= CAMERA_SMOOTH_MIN_SPEED_MPS) {
            val now = SystemClock.elapsedRealtime()
            if (
                !positionController.shouldFollowMovingCamera(
                    now,
                    camaraCalmadaPorTemperatura,
                    hasPreviousPosition = ultimaCamaraPosicion != null
                )
            ) return
            ultimaCamaraPosicion = posicion
            ultimoCamaraBearing = bearing
            actualizarCamaraEnVivo(posicion, bearing)
            return
        }

        val previousPosition = ultimaCamaraPosicion
        val shouldMove = previousPosition == null || positionController.shouldMoveStationaryCamera(
            distanceM = distanciaLatLng(posicion, previousPosition),
            bearingDeltaDegrees = distanciaAngularAbs(bearing, ultimoCamaraBearing),
            calm = camaraCalmadaPorTemperatura
        )
        if (!shouldMove) return

        ultimaCamaraPosicion = posicion
        ultimoCamaraBearing = bearing
        actualizarCamaraEnVivo(posicion, bearing)
    }

    private fun actualizarCamaraEnVivo(posicion: LatLng, bearing: Float): Boolean =
        actualizarCamaraEnVivo(
            posicion = posicion,
            bearing = bearing,
            profile = cameraPolicy.resolve(ultimaVelocidadMps * MPS_TO_KMH)
        )

    private fun actualizarCamaraEnVivo(
        posicion: LatLng,
        bearing: Float,
        profile: MapCameraProfile
    ): Boolean {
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
        map.moveCamera(CameraUpdateFactory.newCameraPosition(camara))
        cameraMoveRevision++
        return true
    }

    private fun registrarMuestraGpsDiagnostic(
        location: Location,
        lat: Double,
        lng: Double,
        tieneBearing: Boolean,
        bearingGps: Float,
        ahoraMs: Long
    ) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        if (ahoraMs - ultimoGpsDiagnosticLogMs < GPS_DIAGNOSTIC_MIN_INTERVAL_MS) return

        ultimoGpsDiagnosticLogMs = ahoraMs
        val speedKmh = if (location.hasSpeed()) location.speed * MPS_TO_KMH else null
        val accuracy = if (location.hasAccuracy()) formatFloat(location.accuracy) else "--"
        val bearing = if (tieneBearing) formatFloat(bearingGps) else "--"
        CanBusDiagnosticLogger.log(
            "GPS_SAMPLE lat=${formatDouble(lat)} lng=${formatDouble(lng)} " +
                "speedKmh=${speedKmh?.let(::formatFloat) ?: "--"} " +
                "bearing=$bearing accuracyM=$accuracy provider=${location.provider ?: "--"}"
        )
    }

    private fun centerOnFallback(position: LatLng, bearing: Float) {
        resumeAutoCenter()
        actualizarCamaraEnVivo(position, bearing)
    }

    private fun centrarCamaraInicial(posicion: LatLng) = centerOnFallback(posicion, ultimoBearing)

    private fun centrarCamaraInicial(posicion: LatLng, bearing: Float) = centerOnFallback(posicion, bearing)

    private fun zoomManually(cameraUpdate: CameraUpdate) {
        if (released.get()) return
        uiHandler.post {
            if (released.get()) return@post
            pauseAutoCenter(SystemClock.elapsedRealtime())
            currentMap()?.moveCamera(cameraUpdate)
        }
    }

    private fun isAutoCenterPaused(): Boolean =
        autoCenterCoordinator.isPaused(SystemClock.elapsedRealtime())

    private fun resumeAutoCenter() {
        uiHandler.removeCallbacks(autoCenterResumeRunnable)
        autoCenterCoordinator.resume()
    }

    private fun resumeAutoCenterAtDeadline() {
        if (released.get()) return
        if (isAutoCenterPaused()) return
        miUbicacion?.let { actualizarCamaraEnVivo(it, ultimoBearing) }
    }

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

    private fun distanciaAngularAbs(a: Float, b: Float): Float {
        var diff = (a - b) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return abs(diff)
    }

    private fun formatFloat(value: Float): String = String.format(Locale.US, "%.1f", value)

    private fun formatDouble(value: Double): String = String.format(Locale.US, "%.6f", value)
}

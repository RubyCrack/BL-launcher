package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.maps.radar.MapRadarCoordinator
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.model.*
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * MapManager v6.3 — Prefs-Cleanup Edition
 *
 * FIXES v6.3:
 *
 *  FIX-PREFS-GETPREFS  onMapReady() usaba getPrefs() para leer RADAR_ON,
 *         abriendo un SharedPreferences adicional en el hilo principal.
 *         Reemplazado por prefsManager.getBoolean() que usa el campo de
 *         instancia ya inicializado. Consistente con FIX-PREFS-ALLOC de v6.2.
 *
 *
 *  FIX-PREFS-ALLOC  resolverTemaDinamico() y onMapReady() instanciaban un
 *         ProfilePrefsManager nuevo en cada llamada mediante constructor directo.
 *         prefsManager ya es un campo de instancia inicializado en la declaración
 *         de clase. Ambos sitios ahora usan ese campo compartido: cero instancias
 *         redundantes en cada cambio de tema o tick de modo noche.
 *
 *  FIX-SYNC-INNECESARIO  ensureIoHandler() estaba anotado @Synchronized, que en
 *         Kotlin adquiere el monitor sobre `this` (el MapManager entero). Todos sus
 *         callers van por postIo(), que solo se invoca desde Main thread (onMapReady
 *         → aplicarEstiloMapa y crearIconoCocheAsync). Sin concurrencia real, el
 *         monitor lock era ruido puro en el hilo más saturado del head unit.
 *         Reemplazado por @MainThread para documentar la invariante sin coste.
 *
 * FIXES heredados de v6.1:
 *
 *  FIX-GPS-SNAPSHOT  Los 6 campos @Volatile del buffer GPS (bufferLat,
 *         bufferLng, bufferTieneBearing, bufferBearingGps, bufferAhoraMs,
 *         bufferLocation) se escribían individualmente desde el hilo GPS
 *         y se leían desde Main. @Volatile garantiza visibilidad individual
 *         pero NO consistencia de conjunto: un tick GPS en vuelo podía
 *         dejar el consumidor leyendo lat nuevo con bearing viejo.
 *         Solución: MapGpsUpdateCoordinator conserva un GpsSnapshot inmutable
 *         en una referencia atómica y entrega solo el último fix pendiente.
 *
 *  FIX-INSTANCIA-RACE  instanciaActiva era un WeakReference estático var
 *         modificado desde inicializar() y liberar() sin sincronización.
 *         Reemplazado por AtomicReference<WeakReference<MapManager>?>,
 *         eliminando el data race sin bloquear.
 *
 *  La consulta, el watchdog y la entrega de radares se delegan en
 *  MapRadarCoordinator; este manager conserva únicamente mapa, GPS y cámara.
 *
 * FIXES heredados de v6.0:
 *
 *  FIX-BEARING-RACE   Estado de bearing e interpolación se escribe dentro de uiHandler.post.
 *  FIX-BITMAP-RACE    bitmapCoche asignado solo en Main (uiHandler.post).
 *  La creación e interpolación del marcador se delegan en MapMarkerMotionController.
 *  FIX-LATLNG-ALLOC   Comparación Manhattan en lugar de LatLng alloc por frame.
 *  FIX-SETFLOATVALUES setFloatValues eliminado del tick GPS.
 *  FIX-DISTBUFFER     FloatArray(1) pre-allocado para distanceBetween.
 *  FIX-CAMERA-INIT    onMapReady centra cámara si GPS ya emitió.
 *  FIX-SAVESTATE      guardarEstado(Bundle) para onSaveInstanceState.
 *  FIX-STYLE-IO       loadRawResourceStyle en ioHandler.
 *  FIX-ICON-IO        BitmapFactory en ioHandler.
 *  FIX-ANIMATOR-LEAK  removeAllListeners antes de cancel() en liberar().
 */
class MapManager(
    context: Context,
    mapView: MapView,
    private val onMapLoaded: (() -> Unit)? = null,
    private val onNavegacion: ((distancia: String, calle: String) -> Unit)? = null,
    onStartupPhase: (StartupMapPhase, String?) -> Unit = { _, _ -> }
) : OnMapReadyCallback {

    companion object {
        private const val ZOOM_NORMAL                = 17.0f
        // TILT=0 OBLIGATORIO para PowerVR GE8300:
        // Con perspectiva (tilt>0) Maps rasteriza superficie 2-3x mayor
        // → fill-rate limitado causa drops de frame sostenidos.
        private const val TILT                       = 0f

        // PERF: fallback conservador cuando el coche está casi parado.
        private const val UMBRAL_CAM_MOVIMIENTO_M    = 2.0f
        // THERMAL-CAM: cadencia calmada en WARM/HOT. Cada moveCamera fuerza un redraw GL
        // del mapa; en el GE8300 bajar la cámara de ~20 Hz a ~5 Hz y exigir más movimiento
        // recorta la carga GPU del tile del mapa sin dejar de seguir la posición.
        private const val UMBRAL_CAM_MOVIMIENTO_CALMADO_M    = 6.0f
        // Deadband del marcador con el coche parado: por debajo de la velocidad de "en marcha"
        // (CAMERA_SMOOTH_MIN_SPEED_MPS) un destino dentro de este radio no relanza la animación
        // del icono. Evita que el jitter del GPS a 0 km/h (~1-2 m, visible en los logs) anime el
        // marcador en el sitio y queme GPU/redibujado en vano.
        private const val MARKER_STATIONARY_DEADBAND_M = 2.0f
        private const val UMBRAL_CAM_ROTACION_GRADOS = 5.0f
        private const val CAMERA_FOLLOW_MIN_FRAME_MS = 50L
        private const val CAMERA_FOLLOW_MIN_FRAME_CALMADO_MS = 200L
        private const val CAMERA_SMOOTH_MIN_SPEED_MPS = 1.0f

        private const val DURACION_INTERP_MS         = 950L
        private const val GPS_DIAGNOSTIC_MIN_INTERVAL_MS = 5_000L
        private const val RADAR_DIAGNOSTIC_MIN_INTERVAL_MS = 30_000L
        private const val MPS_TO_KMH                 = 3.6f

        private const val COCHE_ANCHO_PX             = 48
        private const val COCHE_ALTO_PX              = 80
        private const val LOCATION_ACCURACY_MAX_M    = 80f
        private const val AUTO_CENTER_PAUSE_MS        = 15_000L

        private const val TAG                        = "MapManager"

        // FIX-INSTANCIA-RACE: AtomicReference elimina el data race en
        // inicializar()/liberar() sin bloquear. WeakReference sigue siendo
        // necesaria para no retener el MapManager desde el companion estático.
        private val instanciaActiva =
            AtomicReference<WeakReference<MapManager>?>(null)

        fun getInstancia(): MapManager? = instanciaActiva.get()?.get()
    }

    // Snapshot inmutable transferido de hilo GPS a Main como una sola unidad coherente.
    private data class GpsSnapshot(
        val location:     Location,
        val lat:          Double,
        val lng:          Double,
        val tieneBearing: Boolean,
        val bearingGps:   Float,
        val ahoraMs:      Long
    )

    private val context: Context = context.applicationContext
    private val prefsManager = ProfilePrefsManager(this.context)

    // FIX-MAPVIEW-LEAK: mapView pasa de `val` de constructor a `var` nullable para poder
    // anularlo en liberar(). El MapView de GMS retiene la Activity vía View.mContext; mientras
    // MapManager mantuviese el `val`, cualquier cosa que mantuviese vivo el MapManager (p.ej. un
    // callback de radar en vuelo sobre el pool de OkHttp) pinneaba la HomeActivity destruida.
    // Detectado por LeakCanary: clienteHttp(static) → AsyncCall → onResultado → MapManager →
    // mapView → HomeActivity(mDestroyed=true).
    private var mapView: MapView? = mapView

    var googleMap: GoogleMap? = null
        private set

    private val uiHandler = Handler(Looper.getMainLooper())
    private val liberado   = AtomicBoolean(false)
    private val startupPhaseEmitter = MapStartupPhaseEmitter(onStartupPhase)

    private var marcadorDestino:  Marker? = null
    private var miUbicacion:      LatLng? = null

    private var esModoNocheActivo  = true
    private var modoEstiloUsuario  = "auto"

    private var ultimoBearing:        Float  = 0f

    private var ultimaCamaraPosicion: LatLng? = null
    private var ultimoCamaraBearing:  Float   = -1f
    private var autoCenterPausedUntilMs: Long = 0L
    private var ultimaVelocidadMps: Float = 0f
    private var ultimoGpsDiagnosticLogMs: Long = 0L
    // Cada emisor de radar tiene su PROPIO par firma+timestamp. Antes compartían uno solo, así que
    // RADAR_QUERY_SKIPPED y RADAR_RELEVANT (firmas distintas, ticks alternos) se reseteaban mutuamente
    // el throttle y nunca dedupaban → ~60% del log CAN era ruido. Separarlos restaura el límite de 5 s.
    private var ultimoRadarRelevantLogMs: Long = 0L
    private var ultimaFirmaRadarRelevant: String = ""

    // FIX-DISTBUFFER: pre-allocado para Location.distanceBetween en moverCamaraSiNecesario.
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

    private val markerMotionController = MapMarkerMotionController(
        mapProvider = { googleMap },
        positionController = positionController,
        shouldFollowCamera = { marcadorDestino == null },
        onInitialPosition = ::actualizarCamaraEnVivo,
        onCameraFrame = ::moverCamaraSiNecesario,
        movingSpeedThresholdMps = CAMERA_SMOOTH_MIN_SPEED_MPS,
        defaultAnimationDurationMs = DURACION_INTERP_MS
    )

    private val radarCoordinator = MapRadarCoordinator()
    private val assetLoader = MapAssetLoader()

    private val gpsUpdateCoordinator = MapGpsUpdateCoordinator<GpsSnapshot>(
        schedule = uiHandler::post,
        deliver = { snapshot ->
            if (!liberado.get()) {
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

    fun inicializar(savedInstanceState: Bundle?) {
        // FIX-INSTANCIA-RACE: AtomicReference.set() es thread-safe.
        instanciaActiva.set(WeakReference(this))
        runCatching {
            startupPhaseEmitter.emit(StartupMapPhase.MAP_VIEW_CREATE_START)
            mapView?.onCreate(savedInstanceState)
            startupPhaseEmitter.emit(StartupMapPhase.MAP_VIEW_CREATE_END)
            startupPhaseEmitter.emit(StartupMapPhase.GET_MAP_ASYNC_START)
            mapView?.getMapAsync(this)
            startupPhaseEmitter.emit(StartupMapPhase.GET_MAP_ASYNC_END)
        }.onFailure { error ->
            startupPhaseEmitter.fail(error)
            MapDiagnostics.markError("MapView init: ${error.message ?: error.javaClass.simpleName}")
            Log.e(TAG, "No se pudo inicializar MapView: $error")
        }
    }

    fun iniciar()  { mapView?.onStart() }
    fun reanudar() { mapView?.onResume() }
    fun pausar()   { mapView?.onPause() }
    fun detener()  { mapView?.onStop() }
    fun bajaMemoria() { mapView?.onLowMemory() }

    /**
     * FIX-SAVESTATE: MapView requiere onSaveInstanceState para persistir su
     * estado interno ante kills del LMK. La Activity debe llamar a este método
     * desde su propio onSaveInstanceState.
     */
    fun guardarEstado(outState: Bundle) {
        if (!liberado.get()) mapView?.onSaveInstanceState(outState)
    }

    fun setModoNoche(activo: Boolean) {
        if (esModoNocheActivo == activo) return
        esModoNocheActivo = activo
        if (modoEstiloUsuario == "auto") aplicarEstiloMapa()
    }

    fun setPreferenciaEstilo(modo: String) {
        if (modoEstiloUsuario == modo) return
        modoEstiloUsuario = modo
        aplicarEstiloMapa()
    }

    fun setRadaresActivos(activos: Boolean) {
        radarCoordinator.setEnabled(activos)
    }

    // THERMAL-CAM: en WARM/HOT la cámara sigue la posición a ~5 Hz y con umbral de
    // movimiento mayor. Lo activa HomeActivity.aplicarPresupuestoTermico.
    private var camaraCalmadaPorTemperatura = false

    fun setCamaraCalmada(calmada: Boolean) {
        camaraCalmadaPorTemperatura = calmada
    }

    fun setAnimacionesDecorativas(activas: Boolean) {
        radarCoordinator.setDecorativeAnimations(activas)
    }

    fun liberar() {
        liberado.set(true)
        startupPhaseEmitter.release()
        // FIX-INSTANCIA-RACE: CAS para no borrar una instancia nueva si se
        // creó otra antes de que esta completase liberar().
        instanciaActiva.compareAndSet(
            instanciaActiva.get()?.takeIf { it.get() === this },
            null
        )

        markerMotionController.release()

        radarCoordinator.release()
        gpsUpdateCoordinator.release()
        uiHandler.removeCallbacksAndMessages(null)

        assetLoader.release()

        mapView?.onDestroy()
        // FIX-MAPVIEW-LEAK: soltar el MapView (y el GoogleMap que cuelga de él) tras onDestroy.
        // Sin esto, MapManager retenía el MapView → View.mContext → HomeActivity destruida si algo
        // mantenía vivo el manager (callback de radar en vuelo). Romper la referencia aquí libera la
        // Activity aunque el manager sobreviva unos ms a un callback de OkHttp en curso.
        mapView = null
        googleMap = null

        ultimaCamaraPosicion = null
        ultimoCamaraBearing  = -1f
        ultimaVelocidadMps = 0f
        ultimoGpsDiagnosticLogMs = 0L
        ultimoRadarRelevantLogMs = 0L
        ultimaFirmaRadarRelevant = ""
    }

    override fun onMapReady(map: GoogleMap) {
        if (liberado.get()) return
        startupPhaseEmitter.emit(StartupMapPhase.MAP_READY_START)
        MapDiagnostics.markMapReady()
        googleMap = map

        // FIX-PREFS-GETPREFS: usar prefsManager de instancia en lugar de getPrefs() que abría
        // un SharedPreferences adicional. Consistente con el resto de lecturas de configuración
        // en onMapReady() (FIX-PREFS-ALLOC heredado de v6.2).
        radarCoordinator.setEnabled(prefsManager.getBoolean(Prefs.Key.RADAR_ON, true))

        map.uiSettings.isCompassEnabled      = false
        map.uiSettings.isMapToolbarEnabled   = false
        map.uiSettings.isZoomControlsEnabled = false
        map.isTrafficEnabled                 = false
        map.isBuildingsEnabled               = false
        map.isIndoorEnabled                  = false
        map.setOnCameraMoveStartedListener { reason ->
            if (reason == GoogleMap.OnCameraMoveStartedListener.REASON_GESTURE) {
                autoCenterPausedUntilMs = SystemClock.elapsedRealtime() + AUTO_CENTER_PAUSE_MS
            }
        }
        // WOW Factor: Smart Padding. Movemos el "centro" del mapa a la derecha
        // solo si el dashboard tiene el dock lateral gigante (classic o performance).
        // En "card", el padding arruina el centrado porque el widget flotante es muy pequeño.
        // FIX-PREFS-ALLOC: usa prefsManager de instancia, no un ProfilePrefsManager nuevo.
        val tipoDashboard = prefsManager.getString(Prefs.Key.DASHBOARD_TIPO, Prefs.Default.DASHBOARD_TIPO)
        if (tipoDashboard != "card") {
            val leftPaddingPx = (300 * context.resources.displayMetrics.density).toInt()
            map.setPadding(leftPaddingPx, 0, 0, 0)
        }

        try {
            map.isMyLocationEnabled = false
        } catch (e: SecurityException) {
            MapDiagnostics.markError("Map location permission: ${e.message ?: "SecurityException"}")
            Log.e(TAG, "Permiso ubicación no concedido")
        }

        markerMotionController.setIcon(null)
        crearIconoCocheAsync()
        radarCoordinator.initialize()
        aplicarEstiloMapa()

        // FIX-CAMERA-INIT: centrar la cámara en la última posición conocida
        // si el GPS ya emitió antes de que el mapa estuviera listo.
        miUbicacion?.let(::centrarCamaraInicial) ?: centrarEnUbicacionConfigurada()

        map.setOnMapLoadedCallback {
            if (liberado.get()) return@setOnMapLoadedCallback
            startupPhaseEmitter.emit(StartupMapPhase.MAP_LOADED)
            onMapLoaded?.invoke()
        }
        startupPhaseEmitter.emit(StartupMapPhase.MAP_READY_CONFIGURED)
    }

    private fun aplicarEstiloMapa() {
        val map = googleMap ?: return
        val resId = resolverEstiloMapaResId()
        
        assetLoader.loadStyle(resId, context) { options ->
            if (!liberado.get() && googleMap === map && resolverEstiloMapaResId() == resId) {
                aplicarOpcionesEstilo(map, options)
            }
        }
    }

    fun notificarCambioTemaLauncher() {
        if (modoEstiloUsuario == "theme") {
            aplicarEstiloMapa()
        }
    }

    private fun resolverTemaDinamico(): Int {
        // FIX-PREFS-ALLOC: usa el prefsManager de instancia ya existente en lugar
        // de crear un ProfilePrefsManager nuevo en cada cambio de tema o tick de noche.
        val theme = prefsManager.getString(Prefs.Key.UI_THEME, "Dark")
        return when (theme) {
            "Sky Glass" -> R.raw.map_style_sky_glass
            "Rose Dusk" -> R.raw.map_style_rose_dusk
            "Emerald Night" -> R.raw.map_style_emerald_night
            "Arctic Drive" -> R.raw.map_style_arctic_drive
            "Midnight Drive" -> R.raw.map_style_midnight_drive
            "Dark" -> R.raw.map_style_dark
            "Light" -> R.raw.map_style_light
            else -> R.raw.map_style_theme
        }
    }

    private fun resolverEstiloMapaResId(): Int {
        if (modoEstiloUsuario == "theme") {
            return resolverTemaDinamico()
        }
        return when (modoEstiloUsuario) {
            "light" -> R.raw.map_style_light
            "dark"  -> R.raw.map_style_dark
            "racing" -> R.raw.map_style_racing
            else    -> if (esModoNocheActivo) resolverTemaDinamico() else R.raw.map_style_light
        }
    }

    private fun aplicarOpcionesEstilo(map: GoogleMap, options: MapStyleOptions) {
        try {
            map.setMapStyle(options)
        } catch (e: Exception) {
            MapDiagnostics.markError("Map apply style: ${e.message ?: e.javaClass.simpleName}")
            Log.e(TAG, "No se pudo aplicar el estilo JSON: $e")
        }
    }

    private fun crearIconoCocheAsync() {
        assetLoader.loadCarIcon(context) { _, desc ->
            if (liberado.get()) return@loadCarIcon
            markerMotionController.setIcon(desc)
        }
    }

    fun actualizarPosicion(location: Location) {
        if (liberado.get()) return
        if (!debeAceptarUbicacion(location)) return

        // El coordinador conserva solo el snapshot más reciente mientras Main está ocupado.
        gpsUpdateCoordinator.submit(GpsSnapshot(
            location     = Location(location),
            lat          = location.latitude,
            lng          = location.longitude,
            tieneBearing = location.hasBearing() && location.speed > 0.5f,
            bearingGps   = location.bearing,
            // CONTRATO DE RELOJ: ahoraMs solo se usa para restas de tiempo
            // (velocidad inferida, duración de animación, throttle de log). Debe ser
            // monotónico — SystemClock.elapsedRealtime(), NUNCA System.currentTimeMillis():
            // en la head unit el reloj de pared salta al recibir hora por GPS/CAN tras el
            // boot; un salto atrás dejaría deltaMs<=0 (velocidad inferida clavada en 0) y
            // uno adelante inflaría el dt. Mismo contrato que LocationFusionEngine.
            ahoraMs      = SystemClock.elapsedRealtime()
        ))
    }

    /**
     * Cuerpo del tick GPS ejecutado en Main thread.
     * FIX-COMPLEXITY (S3776): extraído de actualizarPosicion() para reducir
     * complejidad cognitiva. Sin cambio de comportamiento.
     */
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

        if (tieneBearing) ultimoBearing = bearingGps

        val nuevaPosicion = LatLng(nuevoLat, nuevoLng)
        miUbicacion = nuevaPosicion
        markerMotionController.update(
            destination = nuevaPosicion,
            bearing = ultimoBearing,
            speedMps = ultimaVelocidadMps,
            animationDurationMs = positionController.animationDurationMs
        )

        radarCoordinator.queryIfNeeded(googleMap, location, nuevoLat, nuevoLng)
        actualizarSafetyState(location, tieneBearing, bearingGps)

        googleMap?.let { map ->
            radarCoordinator.animateNearby(map, location)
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

    private fun actualizarSafetyState(location: Location, tieneBearing: Boolean, bearingGps: Float) {
        val bearing = if (tieneBearing) bearingGps else null
        val radar = radarCoordinator.relevantRadar(location, bearing)
        MapSafetyState.update(
            headingDegrees = bearing,
            hasHeading = tieneBearing,
            radar = radar
        )
        registrarRadarDiagnostic(location, bearing, radar)
    }

    private fun debeAceptarUbicacion(location: Location): Boolean {
        // AUDIT Codex mapas #2: el primer fix ya NO se acepta incondicionalmente.
        // Antes `if (miUbicacion == null) return true` colaba un primer fix de
        // accuracy pésima (p.ej. fix de red a varios km) → cámara saltando lejos.
        // Ahora el primer fix pasa el mismo filtro de precisión; mientras tanto se
        // mantiene la ubicación configurada (centrarEnUbicacionConfigurada).
        return positionController.acceptsLocation(location.hasAccuracy(), location.accuracy)
    }

    private fun moverCamaraSiNecesario(posicion: LatLng, bearing: Float) {
        if (isAutoCenterPaused()) return

        if (ultimaVelocidadMps >= CAMERA_SMOOTH_MIN_SPEED_MPS) {
            val now = SystemClock.elapsedRealtime()
            if (!positionController.shouldFollowMovingCamera(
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
        ultimoCamaraBearing  = bearing
        actualizarCamaraEnVivo(posicion, bearing)
    }

    private fun actualizarCamaraEnVivo(posicion: LatLng, bearing: Float) {
        // moveCamera en lugar de animateCamera: Maps ya recibe posiciones
        // interpoladas por MapMarkerMotionController. animateCamera añadiría un segundo
        // ValueAnimator que competiría por GPU con el del marcador.

        // FIX-DICTATORIAL-ZOOM: Respetar el zoom manual del usuario.
        // Si forzamos ZOOM_NORMAL en cada tick, el usuario no puede hacer
        // pinch-to-zoom (el mapa volvería violentamente a 17f cada 5 metros).
        if (isAutoCenterPaused()) return

        val currentZoom = googleMap?.cameraPosition?.zoom ?: 0f
        val zoomAplicar = if (currentZoom > 10f) currentZoom else ZOOM_NORMAL

        val camara = CameraPosition.Builder()
            .target(posicion)
            .zoom(zoomAplicar)
            .bearing(bearing)
            .tilt(TILT)
            .build()
        googleMap?.moveCamera(CameraUpdateFactory.newCameraPosition(camara))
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

    private fun registrarRadarDiagnostic(
        location: Location,
        bearing: Float?,
        radar: MapSafetyState.RadarInfo?
    ) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return

        val activeMarkers = radarCoordinator.activeRadarCount()
        val reason = when {
            radar != null -> "selected"
            activeMarkers == 0 -> "none_loaded"
            else -> "none_nearby_or_direction"
        }
        val signature = if (radar != null) {
            "hit:${radar.title}:${radar.distanceText}:${radar.ahead}"
        } else {
            "miss:$reason:$activeMarkers"
        }

        val now = SystemClock.elapsedRealtime()
        if (signature == ultimaFirmaRadarRelevant &&
            now - ultimoRadarRelevantLogMs < RADAR_DIAGNOSTIC_MIN_INTERVAL_MS
        ) {
            return
        }

        ultimaFirmaRadarRelevant = signature
        ultimoRadarRelevantLogMs = now
        CanBusDiagnosticLogger.log(
            "RADAR_RELEVANT detected=${radar != null} reason=$reason activeMarkers=$activeMarkers " +
                "title=${radar?.title?.let(::sanitizeLogValue) ?: "--"} " +
                "distance=${radar?.distanceText?.let(::sanitizeLogValue) ?: "--"} " +
                "ahead=${radar?.ahead ?: false} bearing=${bearing?.let(::formatFloat) ?: "--"} " +
                "lat=${formatDouble(location.latitude)} lng=${formatDouble(location.longitude)}"
        )
    }

    private fun formatFloat(value: Float): String =
        String.format(Locale.US, "%.1f", value)

    private fun formatDouble(value: Double): String =
        String.format(Locale.US, "%.6f", value)

    private fun sanitizeLogValue(value: String): String =
        value.replace(' ', '_').replace('\n', '_').replace('\r', '_')

    private fun isAutoCenterPaused(): Boolean =
        SystemClock.elapsedRealtime() < autoCenterPausedUntilMs

    private fun centrarCamaraInicial(posicion: LatLng) {
        autoCenterPausedUntilMs = 0L
        actualizarCamaraEnVivo(posicion, ultimoBearing)
    }

    private fun centrarEnUbicacionConfigurada() {
        autoCenterPausedUntilMs = 0L
        val lat = prefsManager.getCoordinate(
            Prefs.Key.LAT_DEFAULT,
            Prefs.Key.LAT_DEFAULT_STR,
            Prefs.Default.LAT_DEFAULT
        )
        val lng = prefsManager.getCoordinate(
            Prefs.Key.LON_DEFAULT,
            Prefs.Key.LON_DEFAULT_STR,
            Prefs.Default.LON_DEFAULT
        )
        actualizarCamaraEnVivo(LatLng(lat, lng), 0f)
    }

    private fun distanciaAngularAbs(a: Float, b: Float): Float {
        var diff = (a - b) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return abs(diff)
    }

    fun centrarEnMiUbicacion() {
        if (liberado.get()) return
        miUbicacion?.let { pos ->
            uiHandler.post {
                if (liberado.get()) return@post
                autoCenterPausedUntilMs = 0L
                actualizarCamaraEnVivo(pos, ultimoBearing)
            }
        }
    }

    fun buscar(consulta: String) {
        try {
            val uri    = Uri.parse("geo:0,0?q=${Uri.encode(consulta)}")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
            }
            val target = if (intent.resolveActivity(context.packageManager) != null) intent
            else Intent(Intent.ACTION_VIEW, uri)
            context.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            onNavegacion?.invoke("Calculando...", consulta)
        } catch (e: Exception) {
            Log.e(TAG, "Error abriendo Maps: $e")
        }
    }

    fun limpiarBusqueda() {
        marcadorDestino?.remove()
        marcadorDestino = null
        miUbicacion?.let { pos ->
            uiHandler.post {
                if (liberado.get()) return@post
                autoCenterPausedUntilMs = 0L
                actualizarCamaraEnVivo(pos, ultimoBearing)
            }
        }
    }


    /**
     * FIX-DISTBUFFER: FloatArray(1) pre-allocado — cero alloc por llamada.
     * Solo usado en moverCamaraSiNecesario donde la precisión Haversine
     * es necesaria para el umbral métrico de cámara.
     */
    private fun distanciaLatLng(p1: LatLng, p2: LatLng): Float {
        Location.distanceBetween(
            p1.latitude, p1.longitude,
            p2.latitude, p2.longitude,
            distBuffer
        )
        return distBuffer[0]
    }
}

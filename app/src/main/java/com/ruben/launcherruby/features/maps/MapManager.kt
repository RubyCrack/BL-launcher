package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.maps.data.RadarRepository
import com.ruben.launcherruby.features.maps.render.RadarOverlayManager
import android.animation.ValueAnimator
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
import android.view.animation.LinearInterpolator
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.model.*
import com.ruben.launcherruby.R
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
 *         dejar procesadorGpsRunnable leyendo lat nuevo con bearing viejo.
 *         Solución: un único campo @Volatile gpsSnapshot: GpsSnapshot?
 *         (data class inmutable). Un solo write atómico de referencia,
 *         un solo read. Cero coste adicional — las referencias en JVM
 *         son atómicas por especificación.
 *
 *  FIX-INSTANCIA-RACE  instanciaActiva era un WeakReference estático var
 *         modificado desde inicializar() y liberar() sin sincronización.
 *         Reemplazado por AtomicReference<WeakReference<MapManager>?>,
 *         eliminando el data race sin bloquear.
 *
 *  FIX-RADAR-NULL-MAP  consultarRadaresSiProcede() usaba ZOOM_NORMAL como
 *         fallback si googleMap era null, disparando consultas de radar
 *         antes de que el mapa estuviese listo. Ahora hace early return
 *         si googleMap == null.
 *
 * FIXES heredados de v6.0:
 *
 *  FIX-BEARING-RACE   ultimoBearing, duracionAnimacionActual y
 *         ultimoTickGpsTime se escriben dentro de uiHandler.post.
 *  FIX-BITMAP-RACE    bitmapCoche asignado solo en Main (uiHandler.post).
 *  FIX-ANIM-DEST-NULL animDestino nullable con guard en UpdateListener.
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
    private val onNavegacion: ((distancia: String, calle: String) -> Unit)? = null
) : OnMapReadyCallback {

    companion object {
        private const val ZOOM_NORMAL                = 17.0f
        // TILT=0 OBLIGATORIO para PowerVR GE8300:
        // Con perspectiva (tilt>0) Maps rasteriza superficie 2-3x mayor
        // → fill-rate limitado causa drops de frame sostenidos.
        private const val TILT                       = 0f

        private const val UMBRAL_ROTACION_GRADOS     = 2.0f

        // FIX-LATLNG-ALLOC: umbral en grados para comparación Manhattan.
        // 0.3m / 111_000 m/grado ≈ 2.7e-6 grados. Se usa abs(dLat)+abs(dLng)
        // como métrica Manhattan — válida y suficiente para 0.3m.
        private const val UMBRAL_MOVIMIENTO_DEG      = 2.7e-6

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
        private const val DELTA_FRACTION_MIN         = 0.04f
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

    // FIX-GPS-SNAPSHOT: snapshot inmutable de todos los campos GPS.
    // Un único write atómico de referencia sustituye los 6 @Volatile independientes.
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

    private var marcadorDestino:  Marker? = null
    private var miUbicacion:      LatLng? = null
    private var marcadorPosicion: Marker? = null
    private var iconoCoche:       BitmapDescriptor? = null

    private var esModoNocheActivo  = true
    private var modoEstiloUsuario  = "auto"

    // FIX-BITMAP-RACE: bitmapCoche solo se asigna y lee en Main thread.
    private var bitmapCoche: Bitmap? = null

    // Todos los campos siguientes se leen y escriben únicamente en Main thread.
    private var ultimoBearing:        Float  = 0f
    private var ultimoBearingJNI:     Float  = -1f

    // FIX-BEARING-RACE: escritura dentro de uiHandler.post en procesarTickGpsEnMain.
    private var ultimoTickGpsTime:        Long   = 0L
    private var duracionAnimacionActual:  Long   = DURACION_INTERP_MS

    private var posDesde:       LatLng? = null
    // FIX-ANIM-DEST-NULL: nullable — el UpdateListener comprueba null antes de usar.
    private var animDestino:    LatLng? = null
    private var bearingDesde:   Float   = 0f
    private var bearingFinAnim: Float   = 0f
    private var ultimoFraction: Float   = 0f

    // ultimaPosicionAnim: separados en dos Double para evitar LatLng alloc.
    // FIX-LATLNG-ALLOC: reemplaza ultimaPosicionJNI: LatLng?
    private var ultimaPosAnimLat: Double = Double.MAX_VALUE
    private var ultimaPosAnimLng: Double = Double.MAX_VALUE

    private var ultimaCamaraPosicion: LatLng? = null
    private var ultimoCamaraBearing:  Float   = -1f
    private var autoCenterPausedUntilMs: Long = 0L
    private var ultimoCameraFollowFrameMs: Long = 0L
    private var ultimaVelocidadMps: Float = 0f
    private var ultimoGpsDiagnosticLogMs: Long = 0L
    // Cada emisor de radar tiene su PROPIO par firma+timestamp. Antes compartían uno solo, así que
    // RADAR_QUERY_SKIPPED y RADAR_RELEVANT (firmas distintas, ticks alternos) se reseteaban mutuamente
    // el throttle y nunca dedupaban → ~60% del log CAN era ruido. Separarlos restaura el límite de 5 s.
    private var ultimoRadarRelevantLogMs: Long = 0L
    private var ultimaFirmaRadarRelevant: String = ""
    private var ultimoRadarSkippedLogMs: Long = 0L
    private var ultimaFirmaRadarSkipped: String = ""

    // FIX-DISTBUFFER: pre-allocado para Location.distanceBetween en moverCamaraSiNecesario.
    private val distBuffer = FloatArray(1)

    private val animadorMarcador: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration     = DURACION_INTERP_MS
        interpolator = LinearInterpolator()

        addUpdateListener { va ->
            val fraction = va.animatedFraction
            if (fraction - ultimoFraction < DELTA_FRACTION_MIN) return@addUpdateListener
            ultimoFraction = fraction

            val marker  = marcadorPosicion ?: return@addUpdateListener
            val desde   = posDesde         ?: return@addUpdateListener
            // FIX-ANIM-DEST-NULL: guard nullable
            val destino = animDestino       ?: return@addUpdateListener

            val lat = desde.latitude  + (destino.latitude  - desde.latitude)  * fraction
            val lng = desde.longitude + (destino.longitude - desde.longitude) * fraction

            var delta = bearingFinAnim - bearingDesde
            if (delta > 180f)  delta -= 360f
            if (delta < -180f) delta += 360f
            val rotationActual = bearingDesde + delta * fraction

            if (abs(rotationActual - ultimoBearingJNI) >= UMBRAL_ROTACION_GRADOS) {
                marker.rotation  = rotationActual
                ultimoBearingJNI = rotationActual
            }

            // FIX-LATLNG-ALLOC: comparación Manhattan en grados — cero alloc,
            // cero Haversine. Suficiente para umbral de 0.3m.
            val dLat = lat - ultimaPosAnimLat
            val dLng = lng - ultimaPosAnimLng
            val movido = (if (dLat < 0) -dLat else dLat) +
                    (if (dLng < 0) -dLng else dLng) > UMBRAL_MOVIMIENTO_DEG

            if (movido) {
                // Esta alloc de LatLng sigue siendo necesaria para marker.position.
                // Solo ocurre cuando el marcador realmente se mueve, no en cada frame.
                val posicionActual = LatLng(lat, lng)
                marker.position    = posicionActual
                ultimaPosAnimLat   = lat
                ultimaPosAnimLng   = lng

                if (marcadorDestino == null) {
                    moverCamaraSiNecesario(posicionActual, rotationActual)
                }
            }
        }

        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                animDestino?.let { posDesde = it }
                bearingDesde   = bearingFinAnim
                ultimoFraction = 0f
            }
            override fun onAnimationCancel(animation: android.animation.Animator) {
                val marker = marcadorPosicion
                if (marker != null) posDesde = marker.position
                bearingDesde   = marcadorPosicion?.rotation ?: bearingDesde
                ultimoFraction = 0f
            }
        })
    }

    private val radarRepo    = RadarRepository()
    private val radarOverlay = RadarOverlayManager()
    private var radaresActivos = true
    private var ioThread: HandlerThread? = null
    private var ioHandler: Handler? = null
    private var estiloCacheResId: Int = 0
    private var estiloCacheOptions: MapStyleOptions? = null

    // FIX-GPS-SNAPSHOT: un único campo @Volatile con snapshot inmutable
    // sustituye los 6 campos @Volatile independientes. La asignación de
    // referencia en JVM es atómica, por lo que lectura y escritura concurrentes
    // nunca producen un snapshot parcialmente actualizado.
    @Volatile private var gpsSnapshot: GpsSnapshot? = null
    private val gpsUpdatePending = AtomicBoolean(false)

    private val procesadorGpsRunnable = Runnable {
        gpsUpdatePending.set(false)
        if (liberado.get()) return@Runnable
        // Lectura atómica del snapshot: garantiza que todos los campos
        // pertenecen al mismo tick GPS.
        val snap = gpsSnapshot ?: return@Runnable
        procesarTickGpsEnMain(
            snap.location,
            snap.lat,
            snap.lng,
            snap.tieneBearing,
            snap.bearingGps,
            snap.ahoraMs
        )
    }

    fun inicializar(savedInstanceState: Bundle?) {
        // FIX-INSTANCIA-RACE: AtomicReference.set() es thread-safe.
        instanciaActiva.set(WeakReference(this))
        runCatching {
            mapView?.onCreate(savedInstanceState)
            mapView?.getMapAsync(this)
        }.onFailure { error ->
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
        if (radaresActivos == activos) return
        radaresActivos = activos
        if (!activos) {
            radarRepo.cancelar()
            radarOverlay.limpiar(resetAnchor = true)
        }
    }

    // THERMAL-CAM: en WARM/HOT la cámara sigue la posición a ~5 Hz y con umbral de
    // movimiento mayor. Lo activa HomeActivity.aplicarPresupuestoTermico.
    private var camaraCalmadaPorTemperatura = false

    fun setCamaraCalmada(calmada: Boolean) {
        camaraCalmadaPorTemperatura = calmada
    }

    private fun umbralCamaraMovimientoM(): Float =
        if (camaraCalmadaPorTemperatura) UMBRAL_CAM_MOVIMIENTO_CALMADO_M else UMBRAL_CAM_MOVIMIENTO_M

    private fun cameraFollowMinFrameMs(): Long =
        if (camaraCalmadaPorTemperatura) CAMERA_FOLLOW_MIN_FRAME_CALMADO_MS else CAMERA_FOLLOW_MIN_FRAME_MS

    fun setAnimacionesDecorativas(activas: Boolean) {
        radarOverlay.setAnimacionesDecorativas(activas)
    }

    fun liberar() {
        liberado.set(true)
        // FIX-INSTANCIA-RACE: CAS para no borrar una instancia nueva si se
        // creó otra antes de que esta completase liberar().
        instanciaActiva.compareAndSet(
            instanciaActiva.get()?.takeIf { it.get() === this },
            null
        )

        // FIX-ANIMATOR-LEAK: limpiar listeners ANTES de cancel().
        animadorMarcador.removeAllUpdateListeners()
        animadorMarcador.removeAllListeners()
        animadorMarcador.cancel()

        radarRepo.cancelar()
        radarOverlay.liberar()
        uiHandler.removeCallbacksAndMessages(null)

        // PERF: detener el HandlerThread de IO solo si llegó a crearse.
        val thread = ioThread
        ioHandler?.removeCallbacksAndMessages(null)
        ioHandler = null
        ioThread = null
        if (thread?.isAlive == true) thread.quitSafely()

        mapView?.onDestroy()
        // FIX-MAPVIEW-LEAK: soltar el MapView (y el GoogleMap que cuelga de él) tras onDestroy.
        // Sin esto, MapManager retenía el MapView → View.mContext → HomeActivity destruida si algo
        // mantenía vivo el manager (callback de radar en vuelo). Romper la referencia aquí libera la
        // Activity aunque el manager sobreviva unos ms a un callback de OkHttp en curso.
        mapView = null
        googleMap = null

        // Orden correcto: anular descriptor antes de reciclar el bitmap.
        // FIX-BITMAP-RACE: bitmapCoche solo se toca en Main → recycle seguro.
        iconoCoche = null
        bitmapCoche?.recycle()
        bitmapCoche = null
        gpsSnapshot = null
        gpsUpdatePending.set(false)

        ultimaCamaraPosicion = null
        ultimoCamaraBearing  = -1f
        ultimoCameraFollowFrameMs = 0L
        ultimaVelocidadMps = 0f
        ultimoGpsDiagnosticLogMs = 0L
        ultimoRadarRelevantLogMs = 0L
        ultimaFirmaRadarRelevant = ""
        ultimoRadarSkippedLogMs = 0L
        ultimaFirmaRadarSkipped = ""
    }

    override fun onMapReady(map: GoogleMap) {
        if (liberado.get()) return
        MapDiagnostics.markMapReady()
        googleMap = map

        // FIX-PREFS-GETPREFS: usar prefsManager de instancia en lugar de getPrefs() que abría
        // un SharedPreferences adicional. Consistente con el resto de lecturas de configuración
        // en onMapReady() (FIX-PREFS-ALLOC heredado de v6.2).
        radaresActivos = prefsManager.getBoolean(Prefs.Key.RADAR_ON, true)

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

        iconoCoche = null
        crearIconoCocheAsync()
        radarOverlay.inicializar()
        aplicarEstiloMapa()

        // FIX-CAMERA-INIT: centrar la cámara en la última posición conocida
        // si el GPS ya emitió antes de que el mapa estuviera listo.
        miUbicacion?.let(::centrarCamaraInicial) ?: centrarEnUbicacionConfigurada()

        map.setOnMapLoadedCallback {
            if (liberado.get()) return@setOnMapLoadedCallback
            onMapLoaded?.invoke()
        }
    }

    // PERF: HandlerThread reutilizable para IO de mapa (estilo JSON + bitmap coche).
    // FIX-SYNC-INNECESARIO: @Synchronized eliminado. ensureIoHandler() solo se llama
    // desde postIo(), y postIo() solo se invoca desde Main thread (onMapReady →
    // aplicarEstiloMapa, crearIconoCocheAsync). El monitor lock sobre `this` era
    // trabajo innecesario en el hilo más saturado del head unit.
    @androidx.annotation.MainThread
    private fun ensureIoHandler(): Handler? {
        if (liberado.get()) return null
        ioHandler?.let { return it }

        val thread = HandlerThread("MapManager-IO", android.os.Process.THREAD_PRIORITY_BACKGROUND)
            .also { it.start() }
        ioThread = thread
        return Handler(thread.looper).also { ioHandler = it }
    }

    private fun postIo(task: () -> Unit) {
        val handler = ensureIoHandler() ?: return
        handler.post {
            if (!liberado.get()) task()
        }
    }

    /**
     * FIX-STYLE-IO: loadRawResourceStyle() lee JSON desde res/raw en eMMC lento.
     * Movido a ioHandler para no bloquear Main.
     */
    private fun aplicarEstiloMapa() {
        val map   = googleMap ?: return
        val resId = resolverEstiloMapaResId()
        if (estiloCacheResId == resId) {
            estiloCacheOptions?.let { options ->
                aplicarOpcionesEstilo(map, options)
                return
            }
        }
        val ctx = context
        postIo {
            try {
                val options = MapStyleOptions.loadRawResourceStyle(ctx, resId)
                uiHandler.post {
                    if (!liberado.get() && googleMap === map && resolverEstiloMapaResId() == resId) {
                        estiloCacheResId = resId
                        estiloCacheOptions = options
                        aplicarOpcionesEstilo(map, options)
                    }
                }
            } catch (e: Exception) {
                MapDiagnostics.markError("Map style: ${e.message ?: e.javaClass.simpleName}")
                Log.e(TAG, "No se pudo cargar el estilo JSON: $e")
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

    /**
     * FIX-ICON-IO: BitmapFactory en ioHandler para no bloquear Main.
     * FIX-BITMAP-RACE: bitmapCoche asignado dentro del uiHandler.post final.
     */
    private fun crearIconoCocheAsync() {
        val ctx = context
        postIo {
            val (scaled, desc) = try {
                val opts     = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                val original = BitmapFactory.decodeResource(ctx.resources, R.drawable.ic_c4, opts)
                val bmp      = Bitmap.createScaledBitmap(original, COCHE_ANCHO_PX, COCHE_ALTO_PX, true)
                if (original !== bmp) original.recycle()
                bmp to BitmapDescriptorFactory.fromBitmap(bmp)
            } catch (e: Exception) {
                MapDiagnostics.markError("Map car icon: ${e.message ?: e.javaClass.simpleName}")
                Log.e(TAG, "No se pudo cargar ic_c4.png: $e")
                null to null
            }

            uiHandler.post {
                if (liberado.get() || desc == null || scaled == null) {
                    scaled?.recycle()
                    return@post
                }
                // FIX-BITMAP-RACE: ambas asignaciones en Main — recycle en liberar() es seguro.
                bitmapCoche = scaled
                iconoCoche  = desc
                marcadorPosicion?.setIcon(desc)
            }
        }
    }

    fun actualizarPosicion(location: Location) {
        if (liberado.get()) return
        if (!debeAceptarUbicacion(location)) return

        // FIX-GPS-SNAPSHOT: write atómico de referencia. Un único snapshot
        // inmutable sustituye los 6 campos @Volatile independientes, eliminando
        // la posibilidad de leer un conjunto de campos parcialmente actualizado.
        gpsSnapshot = GpsSnapshot(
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
        )

        if (gpsUpdatePending.compareAndSet(false, true)) {
            uiHandler.post(procesadorGpsRunnable)
        }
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
        val velocidadInferida = calcularVelocidadInferida(nuevoLat, nuevoLng, ahoraMs)
        ultimaVelocidadMps = maxOf(velocidadGps, velocidadInferida)
        registrarMuestraGpsDiagnostic(location, nuevoLat, nuevoLng, tieneBearing, bearingGps, ahoraMs)

        if (ultimoTickGpsTime > 0L) {
            // FIX-INTERPOLATOR-LAG: Permitir tiempos de interpolación bajos (hasta 100ms).
            // Forzar un mínimo de 700ms causaba que en radios con GPS a 5Hz o 10Hz
            // el marcador se moviera a 1/7 de su velocidad real, acumulando un lag
            // progresivo kilométrico a velocidades de autopista.
            duracionAnimacionActual = (ahoraMs - ultimoTickGpsTime).coerceIn(100L, 2000L)
        }
        ultimoTickGpsTime = ahoraMs

        if (tieneBearing) ultimoBearing = bearingGps

        val nuevaPosicion = LatLng(nuevoLat, nuevoLng)
        miUbicacion = nuevaPosicion
        iniciarInterpolacionMarcador(nuevaPosicion)

        consultarRadaresSiProcede(location, nuevoLat, nuevoLng)
        actualizarSafetyState(location, tieneBearing, bearingGps)

        googleMap?.let { map ->
            radarOverlay.animarRadarCercano(map, location)
        }
    }

    private fun calcularVelocidadInferida(nuevoLat: Double, nuevoLng: Double, ahoraMs: Long): Float {
        val posicionAnterior = miUbicacion ?: return 0f
        val deltaMs = ahoraMs - ultimoTickGpsTime
        if (deltaMs <= 0L) return 0f

        Location.distanceBetween(
            posicionAnterior.latitude,
            posicionAnterior.longitude,
            nuevoLat,
            nuevoLng,
            distBuffer
        )
        val distanciaM = distBuffer[0]
        return distanciaM / (deltaMs / 1_000f)
    }

    private fun actualizarSafetyState(location: Location, tieneBearing: Boolean, bearingGps: Float) {
        val bearing = if (tieneBearing) bearingGps else null
        val radar = radarOverlay.radarRelevante(location, bearing)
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
        return !location.hasAccuracy() || location.accuracy <= LOCATION_ACCURACY_MAX_M
    }

    /**
     * Dispara la consulta de radares si el zoom y la distancia lo requieren.
     * FIX-RADAR-NULL-MAP: early return si googleMap == null. Antes se usaba
     * ZOOM_NORMAL como fallback, que está por encima de MIN_ZOOM_LEVEL,
     * disparando consultas antes de que el mapa estuviese inicializado.
     *
     * FIX-SIDEEFFECT-VISIBLE: liberarSiColgado() se llama explícitamente antes
     * de puedeConsultar(). El watchdog ya no está oculto dentro de puedeConsultar().
     */
    private fun consultarRadaresSiProcede(location: Location, lat: Double, lng: Double) {
        if (!radaresActivos) return
        val map = googleMap ?: return          // FIX-RADAR-NULL-MAP
        val zoom = map.cameraPosition.zoom
        if (!radarOverlay.shouldRefresh(location, zoom)) {
            registrarRadarQuerySkipped("no_refresh_zoom_or_distance", location, zoom)
            return
        }

        // Libera primero si hay una consulta colgada, luego comprueba si podemos lanzar.
        radarRepo.liberarSiColgado()
        if (!radarRepo.puedeConsultar()) {
            registrarRadarQuerySkipped("repo_busy_or_backoff", location, zoom)
            return
        }
        registrarRadarQueryStart(location, zoom)

        // FIX-RADAR-CB-LEAK: el callback corre en el pool de OkHttp (cliente estático de
        // proceso). Si capturaba `this` fuerte, una consulta en vuelo durante onDestroy mantenía
        // vivo el MapManager —y con él mapView→Activity— hasta que la respuesta terminara (hasta
        // ~25s con [timeout:10] + readTimeout 15s). Con WeakReference el GC puede reclamar el
        // manager destruido de inmediato; si sigue vivo, entrega en Main con los guards habituales.
        // Tampoco capturamos `map`: se resuelve desde googleMap dentro de entregarRadares.
        val self = WeakReference(this)
        radarRepo.consultar(
            lat = lat,
            lng = lng,
            onResultado = { radares ->
                self.get()?.entregarRadares(radares, location)
            },
            onError = { reason ->
                self.get()?.registrarRadarQueryError(reason, location)
            }
        )
    }

    // AUDIT Codex mapas #3: RadarRepository invoca el callback en el hilo IO de OkHttp.
    // radarOverlay.actualizar() muta estado de mapa (Main): posteamos a Main.
    private fun entregarRadares(radares: List<RadarRepository.RadarInfo>, location: Location) {
        uiHandler.post {
            if (liberado.get() || !radaresActivos) return@post
            val map = googleMap ?: return@post
            registrarRadarQueryResult(radares, location)
            radarOverlay.actualizar(map, radares, location)
        }
    }

    private fun iniciarInterpolacionMarcador(destino: LatLng) {
        val map   = googleMap ?: return
        val icono = iconoCoche

        if (marcadorPosicion == null) {
            val opts = MarkerOptions()
                .position(destino)
                .anchor(0.5f, 0.5f)
                .flat(true)
                .zIndex(50f)
            if (icono != null) opts.icon(icono)
            marcadorPosicion  = map.addMarker(opts)
            posDesde          = destino
            animDestino       = destino
            bearingDesde      = ultimoBearing
            ultimoFraction    = 0f
            ultimaPosAnimLat  = destino.latitude
            ultimaPosAnimLng  = destino.longitude
            actualizarCamaraEnVivo(destino, ultimoBearing)
            return
        }

        // DEADBAND PARADO: con el coche detenido el GPS sigue emitiendo fixes que oscilan ~1-2 m.
        // Sin esto cada fix relanzaba el ValueAnimator, animando el icono en el sitio y quemando
        // GPU/redibujado del marcador en vano. Si vamos por debajo del umbral de "en marcha" y el
        // destino cae dentro del deadband respecto al último destino, no animamos. El primer marcador
        // (marcadorPosicion == null) ya retornó arriba, así que esto nunca bloquea la aparición inicial.
        animDestino?.let { ultimoDestino ->
            if (ultimaVelocidadMps < CAMERA_SMOOTH_MIN_SPEED_MPS) {
                Location.distanceBetween(
                    ultimoDestino.latitude, ultimoDestino.longitude,
                    destino.latitude, destino.longitude,
                    distBuffer
                )
                if (distBuffer[0] < MARKER_STATIONARY_DEADBAND_M) return
            }
        }

        posDesde       = posDesde ?: destino
        animDestino    = destino
        bearingFinAnim = ultimoBearing
        ultimoFraction = 0f

        animadorMarcador.cancel()
        animadorMarcador.duration = duracionAnimacionActual
        // FIX-SETFLOATVALUES: los valores 0f,1f ya están fijados en ofFloat(0f,1f).
        // start() los reutiliza sin allocar PropertyValuesHolder.
        animadorMarcador.start()
    }

    private fun moverCamaraSiNecesario(posicion: LatLng, bearing: Float) {
        if (isAutoCenterPaused()) return

        if (ultimaVelocidadMps >= CAMERA_SMOOTH_MIN_SPEED_MPS) {
            seguirCamaraSuave(posicion, bearing)
            return
        }

        val posicionCambioSuficiente = ultimaCamaraPosicion == null ||
                distanciaLatLng(posicion, ultimaCamaraPosicion!!) >= umbralCamaraMovimientoM()

        val bearingCambioSuficiente = distanciaAngularAbs(bearing, ultimoCamaraBearing) >=
                UMBRAL_CAM_ROTACION_GRADOS

        if (!posicionCambioSuficiente && !bearingCambioSuficiente) return

        ultimaCamaraPosicion = posicion
        ultimoCamaraBearing  = bearing
        actualizarCamaraEnVivo(posicion, bearing)
    }

    private fun seguirCamaraSuave(posicion: LatLng, bearing: Float) {
        val now = SystemClock.elapsedRealtime()
        if (ultimaCamaraPosicion != null &&
            now - ultimoCameraFollowFrameMs < cameraFollowMinFrameMs()
        ) {
            return
        }

        ultimoCameraFollowFrameMs = now
        ultimaCamaraPosicion = posicion
        ultimoCamaraBearing  = bearing
        actualizarCamaraEnVivo(posicion, bearing)
    }

    private fun actualizarCamaraEnVivo(posicion: LatLng, bearing: Float) {
        // moveCamera en lugar de animateCamera: Maps ya recibe posiciones
        // interpoladas por animadorMarcador. animateCamera añadiría un segundo
        // ValueAnimator que compite por GPU con el nuestro.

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

    private fun registrarRadarQueryResult(radares: List<RadarRepository.RadarInfo>, location: Location) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val firstTitle = radares.firstOrNull()?.titulo?.let(::sanitizeLogValue) ?: "--"
        CanBusDiagnosticLogger.log(
            "RADAR_QUERY_RESULT detected=${radares.isNotEmpty()} count=${radares.size} " +
                "lat=${formatDouble(location.latitude)} lng=${formatDouble(location.longitude)} " +
                "firstTitle=$firstTitle"
        )
    }

    private fun registrarRadarQueryStart(location: Location, zoom: Float) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        CanBusDiagnosticLogger.log(
            "RADAR_QUERY_START zoom=${formatFloat(zoom)} activeMarkers=${radarOverlay.activeRadarCount()} " +
                "lat=${formatDouble(location.latitude)} lng=${formatDouble(location.longitude)}"
        )
    }

    private fun registrarRadarQuerySkipped(reason: String, location: Location, zoom: Float) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        val signature = "skip:$reason:${radarOverlay.activeRadarCount()}"
        val now = SystemClock.elapsedRealtime()
        if (signature == ultimaFirmaRadarSkipped &&
            now - ultimoRadarSkippedLogMs < RADAR_DIAGNOSTIC_MIN_INTERVAL_MS
        ) {
            return
        }
        ultimaFirmaRadarSkipped = signature
        ultimoRadarSkippedLogMs = now
        CanBusDiagnosticLogger.log(
            "RADAR_QUERY_SKIPPED reason=$reason zoom=${formatFloat(zoom)} " +
                "activeMarkers=${radarOverlay.activeRadarCount()} " +
                "lat=${formatDouble(location.latitude)} lng=${formatDouble(location.longitude)}"
        )
    }

    private fun registrarRadarQueryError(reason: String, location: Location) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return
        CanBusDiagnosticLogger.log(
            "RADAR_QUERY_ERROR reason=${sanitizeLogValue(reason)} " +
                "lat=${formatDouble(location.latitude)} lng=${formatDouble(location.longitude)}"
        )
    }

    private fun registrarRadarDiagnostic(
        location: Location,
        bearing: Float?,
        radar: MapSafetyState.RadarInfo?
    ) {
        if (!CanBusDiagnosticLogger.isAcceptingEvents) return

        val activeMarkers = radarOverlay.activeRadarCount()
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

package com.ruben.launcherruby.utils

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
import android.util.Log
import android.view.animation.LinearInterpolator
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.model.*
import com.ruben.launcherruby.R
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * MapManager v6.0 — AC8257 Hardened Edition
 *
 * FIXES v6.0 sobre v5.0:
 *
 *  FIX-BEARING-RACE  ultimoBearing se escribía en el hilo del callback GPS,
 *         antes del uiHandler.post, y se leía en Main dentro del post.
 *         El comentario de v5.0 decía "escrito en Main via uiHandler.post"
 *         pero era incorrecto: la escritura estaba fuera del bloque post.
 *         Fix: toda la lógica de bearing, duracionAnimacionActual y
 *         ultimoTickGpsTime se mueve dentro del uiHandler.post, garantizando
 *         que escritura y lectura ocurren siempre en Main thread.
 *
 *  FIX-BITMAP-RACE  crearIconoCocheAsync() asignaba `bitmapCoche = scaled`
 *         en el ioThread (hilo de fondo), mientras liberar() hacía
 *         bitmapCoche?.recycle() en Main sin ninguna sincronización.
 *         Ventana de riesgo: el ioThread crea el BitmapDescriptor mientras
 *         Main ya reciclaba el bitmap subyacente → uso after free.
 *         Fix: `bitmapCoche = scaled` se mueve dentro del uiHandler.post
 *         final de crearIconoCocheAsync(), haciendo que el bitmap sea
 *         "propiedad" exclusiva de Main desde el primer acceso.
 *
 *  FIX-ANIM-DEST-NULL  animDestino estaba inicializado a LatLng(0.0, 0.0).
 *         Si el animador arrancase antes de que iniciarInterpolacionMarcador
 *         lo configure (race de arranque), el marcador saltaría al ecuador.
 *         Cambiado a LatLng? nullable con guard en el UpdateListener,
 *         igual que posDesde.
 *
 *  FIX-LATLNG-ALLOC  El UpdateListener del animador creaba LatLng(lat, lng)
 *         en cada frame (hasta 20 veces/s). Reemplazado por comparación
 *         Manhattan directa en grados: evita LatLng alloc Y la llamada
 *         Haversine de distanciaLatLng en el hot path del animador.
 *         distanciaLatLng se conserva solo para moverCamaraSiNecesario,
 *         donde la precisión métrica es necesaria.
 *
 *  FIX-SETFLOATVALUES  setFloatValues(0f, 1f) en cada tick GPS allocaba
 *         un PropertyValuesHolder interno en ValueAnimator aunque los
 *         valores no cambiasen nunca. Eliminado: los valores se fijan una
 *         sola vez en la declaración (ofFloat(0f, 1f)) y start() los reutiliza.
 *
 * FIXES heredados de v5.0:
 *
 *  FIX-DISTBUFFER    FloatArray(1) pre-allocado para Location.distanceBetween.
 *  FIX-CAMERA-INIT   onMapReady centra cámara si GPS ya emitió posición.
 *  FIX-SAVESTATE     guardarEstado(Bundle) para onSaveInstanceState.
 *  FIX-STYLE-IO      loadRawResourceStyle en ioHandler, no en Main.
 *  FIX-ICON-IO       BitmapFactory.decodeResource en ioHandler, no en Main.
 *  FIX-ANIMATOR-LEAK removeAllListeners antes de cancel() en liberar().
 */
class MapManager(
    context: Context,
    private val mapView: MapView,
    private val onNavegacion: ((distancia: String, calle: String) -> Unit)? = null
) : OnMapReadyCallback {

    companion object {
        private const val ZOOM_NORMAL                = 17f
        // TILT=0 OBLIGATORIO para PowerVR GE8300:
        // Con perspectiva (tilt>0) Maps rasteriza superficie 2-3x mayor
        // → fill-rate limitado causa drops de frame sostenidos.
        private const val TILT                       = 0f

        private const val UMBRAL_ROTACION_GRADOS     = 2.0f
        private const val UMBRAL_MOVIMIENTO_M        = 0.3f

        // FIX-LATLNG-ALLOC: umbral en grados para comparación Manhattan.
        // 0.3m / 111_000 m/grado ≈ 2.7e-6 grados. Se usa abs(dLat)+abs(dLng)
        // como métrica Manhattan — válida y suficiente para 0.3m.
        private const val UMBRAL_MOVIMIENTO_DEG      = 2.7e-6

        // PERF: 5m reduce llamadas a moveCamera() respecto al anterior 2m.
        private const val UMBRAL_CAM_MOVIMIENTO_M    = 5.0f
        private const val UMBRAL_CAM_ROTACION_GRADOS = 5.0f

        private const val DURACION_INTERP_MS         = 950L
        private const val DELTA_FRACTION_MIN         = 0.04f

        private const val COCHE_ANCHO_PX             = 48
        private const val COCHE_ALTO_PX              = 80
        private const val LOCATION_ACCURACY_MAX_M    = 80f

        private const val TAG                        = "MapManager"

        private var instanciaActiva: WeakReference<MapManager>? = null

        fun getInstancia(): MapManager? = instanciaActiva?.get()
    }

    private val context: Context = context.applicationContext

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
    // crearIconoCocheAsync mueve la asignación dentro del uiHandler.post final.
    private var bitmapCoche: Bitmap? = null

    // Todos los campos siguientes se leen y escriben únicamente en Main thread
    // (dentro de uiHandler.post o en métodos llamados desde Main).
    private var ultimoBearing:        Float  = 0f
    private var ultimoBearingJNI:     Float  = -1f

    // FIX-BEARING-RACE: estos campos se escriben ahora dentro del uiHandler.post
    // en actualizarPosicion(), garantizando que escritura y lectura son Main-only.
    private var ultimoTickGpsTime:        Long   = 0L
    private var duracionAnimacionActual:  Long   = DURACION_INTERP_MS

    private var posDesde:       LatLng? = null
    // FIX-ANIM-DEST-NULL: nullable — el UpdateListener comprueba null antes de usar.
    private var animDestino:    LatLng? = null
    private var bearingDesde:   Float   = 0f
    private var bearingFinAnim: Float   = 0f
    private var ultimoFraction: Float   = 0f

    // ultimaPosicionAnim: latitud y longitud del marcador en el último frame
    // emitido por el animador. Separados en dos Double para evitar LatLng alloc.
    // FIX-LATLNG-ALLOC: reemplaza ultimaPosicionJNI: LatLng?
    private var ultimaPosAnimLat: Double = Double.MAX_VALUE
    private var ultimaPosAnimLng: Double = Double.MAX_VALUE

    private var ultimaCamaraPosicion: LatLng? = null
    private var ultimoCamaraBearing:  Float   = -1f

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

            // FIX-LATLNG-ALLOC: comparación Manhattan en grados — cero alloc,
            // cero Haversine. Suficiente para umbral de 0.3m.
            val dLat = lat - ultimaPosAnimLat
            val dLng = lng - ultimaPosAnimLng
            val movido = (if (dLat < 0) -dLat else dLat) +
                    (if (dLng < 0) -dLng else dLng) > UMBRAL_MOVIMIENTO_DEG

            if (movido) {
                // FIX-LATLNG-ALLOC: esta alloc de LatLng sigue siendo necesaria
                // para marker.position — la SDK la requiere. Pero ahora solo se
                // crea cuando el marcador realmente se mueve, no en cada frame.
                marker.position    = LatLng(lat, lng)
                ultimaPosAnimLat   = lat
                ultimaPosAnimLng   = lng

                if (marcadorDestino == null) {
                    moverCamaraSiNecesario(marker.position, marker.rotation)
                }
            }

            var delta = bearingFinAnim - bearingDesde
            if (delta > 180f)  delta -= 360f
            if (delta < -180f) delta += 360f
            val rotationActual = bearingDesde + delta * fraction

            if (abs(rotationActual - ultimoBearingJNI) >= UMBRAL_ROTACION_GRADOS) {
                marker.rotation  = rotationActual
                ultimoBearingJNI = rotationActual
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

    @Volatile private var bufferLocation: Location? = null
    @Volatile private var bufferLat: Double = 0.0
    @Volatile private var bufferLng: Double = 0.0
    @Volatile private var bufferTieneBearing: Boolean = false
    @Volatile private var bufferBearingGps: Float = 0f
    @Volatile private var bufferAhoraMs: Long = 0L
    private val gpsUpdatePending = AtomicBoolean(false)

    private val procesadorGpsRunnable = Runnable {
        gpsUpdatePending.set(false)
        if (liberado.get()) return@Runnable

        val loc = bufferLocation ?: return@Runnable
        procesarTickGpsEnMain(
            loc,
            bufferLat,
            bufferLng,
            bufferTieneBearing,
            bufferBearingGps,
            bufferAhoraMs
        )
    }

    fun inicializar(savedInstanceState: Bundle?) {
        instanciaActiva = WeakReference(this)
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync(this)
    }

    fun iniciar()  { mapView.onStart() }
    fun reanudar() { mapView.onResume() }
    fun pausar()   { mapView.onPause() }
    fun detener()  { mapView.onStop() }
    fun bajaMemoria() { mapView.onLowMemory() }

    /**
     * FIX-SAVESTATE: MapView requiere onSaveInstanceState para persistir su
     * estado interno ante kills del LMK. La Activity debe llamar a este método
     * desde su propio onSaveInstanceState.
     */
    fun guardarEstado(outState: Bundle) {
        if (!liberado.get()) mapView.onSaveInstanceState(outState)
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
        if (!activos) googleMap?.let { radarOverlay.actualizar(it, emptyList(), null) }
    }

    fun liberar() {
        liberado.set(true)
        if (instanciaActiva?.get() === this) instanciaActiva = null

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

        mapView.onDestroy()

        // Orden correcto: anular descriptor antes de reciclar el bitmap subyacente.
        // FIX-BITMAP-RACE: bitmapCoche solo se toca en Main, por lo que este
        // recycle en Main es seguro sin sincronización adicional.
        iconoCoche = null
        bitmapCoche?.recycle()
        bitmapCoche = null
        bufferLocation = null
        gpsUpdatePending.set(false)

        ultimaCamaraPosicion = null
        ultimoCamaraBearing  = -1f
    }

    override fun onMapReady(map: GoogleMap) {
        if (liberado.get()) return
        googleMap = map

        radaresActivos = getPrefs().getBoolean(Prefs.Key.RADAR_ON, true)

        map.uiSettings.isCompassEnabled      = false
        map.uiSettings.isMapToolbarEnabled   = false
        map.uiSettings.isZoomControlsEnabled = false
        map.isTrafficEnabled                 = false
        map.isBuildingsEnabled               = false
        map.isIndoorEnabled                  = false
        try {
            map.isMyLocationEnabled = false
        } catch (e: SecurityException) {
            Log.e(TAG, "Permiso ubicación no concedido")
        }

        iconoCoche = null
        crearIconoCocheAsync()
        radarOverlay.inicializar()
        aplicarEstiloMapa()

        // FIX-CAMERA-INIT: centrar la cámara en la última posición conocida
        // si el GPS ya emitió antes de que el mapa estuviera listo.
        miUbicacion?.let { pos ->
            actualizarCamaraEnVivo(pos, ultimoBearing)
        }
    }

    // PERF: HandlerThread reutilizable para IO de mapa (estilo JSON + bitmap coche).
    // Un solo hilo de fondo es suficiente — ambas operaciones son cortas y secuenciales.
    @Synchronized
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
                    if (!liberado.get()) {
                        estiloCacheResId = resId
                        estiloCacheOptions = options
                        aplicarOpcionesEstilo(map, options)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo cargar el estilo JSON: $e")
            }
        }
    }

    private fun resolverEstiloMapaResId(): Int {
        return when (modoEstiloUsuario) {
            "light" -> R.raw.map_style_light
            "dark"  -> R.raw.map_style_dark
            else    -> if (esModoNocheActivo) R.raw.map_style_dark else R.raw.map_style_light
        }
    }

    private fun aplicarOpcionesEstilo(map: GoogleMap, options: MapStyleOptions) {
        try {
            map.setMapStyle(options)
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo aplicar el estilo JSON: $e")
        }
    }

    /**
     * FIX-ICON-IO: BitmapFactory.decodeResource en eMMC lento bloqueaba Main.
     * Movido a ioHandler.
     *
     * FIX-BITMAP-RACE: bitmapCoche se asigna ahora dentro del uiHandler.post
     * final, haciendo que el bitmap sea propiedad exclusiva de Main desde el
     * primer momento. liberar() puede hacer recycle() en Main sin riesgo de
     * que el ioThread esté usando el mismo bitmap simultáneamente.
     */
    private fun crearIconoCocheAsync() {
        val ctx = context
        postIo {
            val (scaled, desc) = try {
                val opts     = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                val original = BitmapFactory.decodeResource(ctx.resources, R.drawable.ic_c4, opts)
                val bmp      = Bitmap.createScaledBitmap(original, COCHE_ANCHO_PX, COCHE_ALTO_PX, true)
                if (original !== bmp) original.recycle()
                // BitmapDescriptorFactory.fromBitmap copia el bitmap internamente —
                // la creación del descriptor aquí en IO es segura.
                bmp to BitmapDescriptorFactory.fromBitmap(bmp)
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo cargar ic_c4.png: $e")
                null to null
            }

            uiHandler.post {
                if (liberado.get() || desc == null || scaled == null) {
                    // Si liberado, reciclar el bitmap que nadie va a usar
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

        bufferLocation = location
        bufferLat = location.latitude
        bufferLng = location.longitude
        bufferTieneBearing = location.hasBearing() && location.speed > 0.5f
        bufferBearingGps = location.bearing
        bufferAhoraMs = System.currentTimeMillis()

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
        if (ultimoTickGpsTime > 0L) {
            duracionAnimacionActual = (ahoraMs - ultimoTickGpsTime).coerceIn(700L, 1500L)
        }
        ultimoTickGpsTime = ahoraMs

        if (tieneBearing) ultimoBearing = bearingGps

        val nuevaPosicion = LatLng(nuevoLat, nuevoLng)
        miUbicacion = nuevaPosicion
        iniciarInterpolacionMarcador(nuevaPosicion)

        consultarRadaresSiProcede(location, nuevoLat, nuevoLng)
    }

    private fun debeAceptarUbicacion(location: Location): Boolean {
        if (miUbicacion == null) return true
        return !location.hasAccuracy() || location.accuracy <= LOCATION_ACCURACY_MAX_M
    }

    /**
     * Dispara la consulta de radares si el zoom y la distancia lo requieren.
     * FIX-COMPLEXITY (S3776): extraído para eliminar el lambda anidado dentro
     * de procesarTickGpsEnMain. Siempre llamado desde Main thread.
     */
    private fun consultarRadaresSiProcede(location: Location, lat: Double, lng: Double) {
        if (!radaresActivos) return
        val zoom = googleMap?.cameraPosition?.zoom ?: ZOOM_NORMAL
        if (!radarOverlay.shouldRefresh(location, zoom)) return

        radarRepo.consultar(lat, lng) { radares ->
            if (liberado.get() || !radaresActivos) return@consultar
            googleMap?.let { map -> radarOverlay.actualizar(map, radares, location) }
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

        posDesde       = posDesde ?: destino
        animDestino    = destino
        bearingFinAnim = ultimoBearing
        ultimoFraction = 0f

        animadorMarcador.cancel()
        animadorMarcador.duration = duracionAnimacionActual
        // FIX-SETFLOATVALUES: no se llama setFloatValues aquí — los valores
        // 0f,1f ya están fijados en ofFloat(0f,1f) de la declaración.
        // start() los reutiliza sin allocar PropertyValuesHolder.
        animadorMarcador.start()
    }

    private fun moverCamaraSiNecesario(posicion: LatLng, bearing: Float) {
        val posicionCambioSuficiente = ultimaCamaraPosicion == null ||
                distanciaLatLng(posicion, ultimaCamaraPosicion!!) >= UMBRAL_CAM_MOVIMIENTO_M

        val bearingCambioSuficiente = distanciaAngularAbs(bearing, ultimoCamaraBearing) >=
                UMBRAL_CAM_ROTACION_GRADOS

        if (!posicionCambioSuficiente && !bearingCambioSuficiente) return

        ultimaCamaraPosicion = posicion
        ultimoCamaraBearing  = bearing
        actualizarCamaraEnVivo(posicion, bearing)
    }

    private fun actualizarCamaraEnVivo(posicion: LatLng, bearing: Float) {
        // moveCamera en lugar de animateCamera: Maps ya recibe posiciones
        // interpoladas por animadorMarcador. animateCamera añadiría un segundo
        // ValueAnimator interno que compite por GPU con el nuestro.
        val camara = CameraPosition.Builder()
            .target(posicion)
            .zoom(ZOOM_NORMAL)
            .bearing(bearing)
            .tilt(TILT)
            .build()
        googleMap?.moveCamera(CameraUpdateFactory.newCameraPosition(camara))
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
                actualizarCamaraEnVivo(pos, ultimoBearing)
            }
        }
    }

    private fun getPrefs(): android.content.SharedPreferences =
        context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)

    /**
     * FIX-DISTBUFFER: FloatArray(1) pre-allocado — cero alloc por llamada.
     * Solo se usa en moverCamaraSiNecesario, donde la precisión Haversine
     * es necesaria para el umbral métrico de 5m.
     * El hot path del animador usa comparación Manhattan (ver UMBRAL_MOVIMIENTO_DEG).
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

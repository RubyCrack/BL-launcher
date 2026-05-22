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
import android.os.Looper
import android.util.Log
import android.view.animation.LinearInterpolator
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.ruben.launcherruby.R
import kotlin.math.abs

/**
 * Responsabilidad: ciclo de vida del MapView, movimiento de cámara
 * y coordinación entre RadarRepository y RadarOverlayManager.
 *
 * Ya NO gestiona HTTP ni iconos de radar directamente.
 *
 * INTERPOLACIÓN: el marcador del coche se mueve frame a frame entre la posición
 * GPS anterior y la nueva usando un ValueAnimator. Esto elimina los "saltos"
 * de 1s que se percibían aunque el GPS actualizase correctamente.
 */
class MapManager(
    private val context: Context,
    private val mapView: MapView,
    private val onNavegacion: ((distancia: String, calle: String) -> Unit)? = null
) : OnMapReadyCallback {

    var googleMap: GoogleMap? = null
        private set

    // ── UI thread handler — para mover marcador y cámara de forma segura ──
    private val uiHandler = Handler(Looper.getMainLooper())

    private var marcadorDestino: Marker? = null
    private var miUbicacion: LatLng? = null

    // Marcador del coche propio
    private var marcadorPosicion: Marker? = null
    private var iconoCoche: BitmapDescriptor? = null

    // @Volatile: compartido entre hilo GPS y UI thread
    @Volatile private var ultimoBearing: Float = 0f

    // ── Interpolación del marcador ──────────────────────────────────────────
    // posDesde: última posición confirmada por GPS (punto de partida de la animación)
    // posHasta: nueva posición GPS recibida (destino de la animación)
    // El ValueAnimator interpola entre ambas en el intervalo GPS (~1s),
    // produciendo movimiento suave a la frecuencia de vsync del dispositivo.
    private var posDesde: LatLng? = null
    private var animadorMarcador: ValueAnimator? = null

    // Interpolación del bearing (rotación del coche): evita saltos bruscos al girar
    private var bearingDesde: Float = 0f

    // Colaboradores
    private val radarRepo    = RadarRepository()
    private val radarOverlay = RadarOverlayManager()

    // Control de distancia para re-consulta
    private var ultimaPosicionRadar: Location? = null
    private var primeraConsultaHecha = false

    companion object {
        private const val ZOOM_NORMAL           = 18f
        private const val TILT                  = 0f

        private const val DIST_CIUDAD_M         = 400f
        private const val DIST_CARRETERA_M      = 250f
        private const val DIST_AUTOPISTA_M      = 150f

        // FIX GE8300: 1200 ms — libera ciclos de render respecto al original de 800 ms.
        private const val INTERVALO_CAMARA_MS   = 1200L
        private const val UMBRAL_BEARING_GRADOS = 15f

        // Duración de la animación del marcador.
        // Debe ser ≤ el intervalo GPS para que la animación termine justo antes
        // de que llegue el siguiente punto. 900 ms deja 100 ms de margen.
        private const val DURACION_INTERP_MS    = 900L

        private const val COCHE_ANCHO_PX = 48
        private const val COCHE_ALTO_PX  = 80

        private const val TAG = "MapManager"
    }

    private var ultimoMovimientoCamara = 0L
    private var ultimoBearingCamara: Float = 0f

    // ── Ciclo de vida ──
    fun inicializar(savedInstanceState: Bundle?) {
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync(this)
    }

    fun reanudar() { mapView.onResume() }
    fun pausar()   { mapView.onPause() }

    fun liberar() {
        // Cancelar el animador antes que el handler para evitar posts huérfanos
        animadorMarcador?.cancel()
        animadorMarcador = null

        radarRepo.cancelar()
        radarOverlay.liberar()
        uiHandler.removeCallbacksAndMessages(null)
        mapView.onDestroy()
    }

    // ── Mapa listo (siempre en UI thread) ──
    override fun onMapReady(map: GoogleMap) {
        googleMap = map

        map.uiSettings.isCompassEnabled      = false
        map.uiSettings.isMapToolbarEnabled   = false
        map.uiSettings.isZoomControlsEnabled = false
        map.isTrafficEnabled                 = false
        map.isBuildingsEnabled               = false
        // FIX GE8300: desactivar geometría de interiores.
        map.isIndoorEnabled                  = false

        try {
            map.isMyLocationEnabled = false
        } catch (e: SecurityException) {
            Log.e(TAG, "Permiso ubicación no concedido")
        }

        iconoCoche = crearIconoCoche()
        radarOverlay.inicializar()
        aplicarEstiloMapa()
    }

    private fun aplicarEstiloMapa() {
        try {
            val ok = googleMap?.setMapStyle(
                MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_dark)
            )
            if (ok == false) Log.e(TAG, "Error al aplicar el estilo JSON.")
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo cargar el estilo: $e")
        }
    }

    private fun crearIconoCoche(): BitmapDescriptor? {
        return try {
            val original = BitmapFactory.decodeResource(context.resources, R.drawable.ic_c4)
            val scaled   = Bitmap.createScaledBitmap(original, COCHE_ANCHO_PX, COCHE_ALTO_PX, true)
            if (original != scaled) original.recycle()
            val descriptor = BitmapDescriptorFactory.fromBitmap(scaled)
            scaled.recycle()
            descriptor
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo cargar ic_c4.png: $e")
            null
        }
    }

    // ── Actualizar posición — puede llamarse desde cualquier hilo ──
    fun actualizarPosicion(location: Location) {
        val nuevaPosicion = LatLng(location.latitude, location.longitude)
        miUbicacion = nuevaPosicion

        if (location.hasBearing() && location.speed > 0.5f) {
            ultimoBearing = location.bearing
        }

        uiHandler.post {
            iniciarInterpolacionMarcador(nuevaPosicion)
            if (marcadorDestino == null) {
                moverCamaraThrottled(nuevaPosicion)
            }
        }

        if (radarRepo.puedeConsultar()) {
            val distanciaMin      = distanciaConsulta(location.speed)
            val distanciaRecorida = ultimaPosicionRadar?.distanceTo(location) ?: 0f

            if (!primeraConsultaHecha || distanciaRecorida >= distanciaMin) {
                primeraConsultaHecha = true
                ultimaPosicionRadar  = location
                radarRepo.consultar(location.latitude, location.longitude) { radares ->
                    googleMap?.let { map ->
                        radarOverlay.actualizar(map, radares)
                    }
                }
            }
        }
    }

    // ── Interpolación suave del marcador — solo llamar desde UI thread ──────
    //
    // Cada vez que llega un punto GPS nuevo:
    //   1. Cancelamos la animación anterior (si aún no terminó, partimos desde
    //      donde se quedó para no "teleportar" el marcador).
    //   2. Lanzamos un ValueAnimator de 0f → 1f con duración DURACION_INTERP_MS.
    //   3. En cada frame, interpolamos lat/lng y bearing linealmente y los
    //      aplicamos directamente al Marker — sin crear objetos nuevos por frame.
    //
    // Por qué ValueAnimator en lugar de una coroutine con delay():
    //   - ValueAnimator usa el Choreographer de Android, que sincroniza con vsync.
    //   - Una coroutine con delay(16) no garantiza sincronización con el frame,
    //     puede acumularse y produce micro-stutters en el Cortex-A53.
    private fun iniciarInterpolacionMarcador(destino: LatLng) {
        val map   = googleMap ?: return
        val icono = iconoCoche ?: return

        // Primera posición: crear el marcador y salir (nada que interpolar aún)
        if (marcadorPosicion == null) {
            marcadorPosicion = map.addMarker(
                MarkerOptions()
                    .position(destino)
                    .icon(icono)
                    .anchor(0.5f, 0.5f)
                    .flat(true)
                    .zIndex(20f)
            )
            posDesde     = destino
            bearingDesde = ultimoBearing
            return
        }

        // Punto de partida: donde el animador anterior se detuvo (o el último GPS)
        val desde       = posDesde ?: destino
        val bearingFin  = ultimoBearing

        // Cancelar sin resetear — el update listener ya no disparará más callbacks
        animadorMarcador?.cancel()

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration    = DURACION_INTERP_MS
            interpolator = LinearInterpolator()   // velocidad constante, sin ease-in/out

            addUpdateListener { va ->
                val t      = va.animatedValue as Float
                val marker = marcadorPosicion ?: return@addUpdateListener

                // Interpolación lineal de latitud y longitud
                val lat = desde.latitude  + (destino.latitude  - desde.latitude)  * t
                val lng = desde.longitude + (destino.longitude - desde.longitude) * t
                marker.position = LatLng(lat, lng)

                // Interpolación del bearing: elegir el camino corto en el círculo
                // para evitar que el coche gire 350° en lugar de 10° al cruzar 0°/360°
                var delta = bearingFin - bearingDesde
                if (delta > 180f)  delta -= 360f
                if (delta < -180f) delta += 360f
                marker.rotation = bearingDesde + delta * t
            }
        }

        // Guardar posición final para que la siguiente animación parta desde aquí
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                posDesde     = destino
                bearingDesde = bearingFin
            }
            override fun onAnimationCancel(animation: android.animation.Animator) {
                // Guardar la posición actual interpolada como nuevo punto de partida
                val marker = marcadorPosicion
                if (marker != null) posDesde = marker.position
                bearingDesde = marcadorPosicion?.rotation ?: bearingDesde
            }
        })

        animadorMarcador = animator
        animator.start()
    }

    // ── Throttle de cámara — solo llamar desde UI thread ──
    private fun moverCamaraThrottled(posicion: LatLng) {
        val ahora = System.currentTimeMillis()
        // FIX GE8300: solo el tiempo limita la frecuencia — eliminado el bypass por bearing
        if (ahora - ultimoMovimientoCamara < INTERVALO_CAMARA_MS) return

        ultimoMovimientoCamara = ahora
        ultimoBearingCamara    = ultimoBearing

        moverCamara(posicion)
    }

    private fun moverCamara(posicion: LatLng) {
        val camara = CameraPosition.Builder()
            .target(posicion)
            .zoom(ZOOM_NORMAL)
            .bearing(ultimoBearing)
            .tilt(TILT)
            .build()
        googleMap?.moveCamera(CameraUpdateFactory.newCameraPosition(camara))
    }

    fun centrarEnMiUbicacion() {
        miUbicacion?.let { uiHandler.post { moverCamara(it) } }
    }

    // ── Buscador ──
    fun buscar(consulta: String) {
        try {
            val uri    = Uri.parse("geo:0,0?q=${Uri.encode(consulta)}")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
            }
            val target = if (intent.resolveActivity(context.packageManager) != null) intent
            else Intent(Intent.ACTION_VIEW, uri)
            context.startActivity(target)
            onNavegacion?.invoke("Calculando...", consulta)
        } catch (e: Exception) {
            Log.e(TAG, "Error abriendo Maps: $e")
        }
    }

    fun limpiarBusqueda() {
        marcadorDestino?.remove()
        marcadorDestino = null
        miUbicacion?.let { uiHandler.post { moverCamara(it) } }
    }

    // ── Helpers ──
    private fun distanciaConsulta(speedMs: Float): Float = when {
        speedMs * 3.6f > 100 -> DIST_AUTOPISTA_M
        speedMs * 3.6f > 50  -> DIST_CARRETERA_M
        else                  -> DIST_CIUDAD_M
    }
}
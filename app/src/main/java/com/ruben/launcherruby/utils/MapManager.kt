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
import android.os.SystemClock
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
 *
 * OPTIMIZACIONES GE8300:
 *  - El bitmap del coche NO se recicla hasta liberar() — fromBitmap() en Maps GL
 *    puede diferir la copia a textura y leer memoria liberada si se recicla antes.
 *  - El ValueAnimator corre a ~30 fps (32 ms/frame) en lugar de vsync completo
 *    para reducir llamadas JNI a marker.position / marker.rotation a la mitad.
 *  - moverCamara se retrasa 50 ms para evitar coincidir con el primer frame del
 *    animador y provocar un doble redraw en el mismo vsync.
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

    // FIX GE8300: mantener el Bitmap vivo hasta liberar().
    // BitmapDescriptorFactory.fromBitmap() en Maps GL puede diferir la copia a
    // textura nativa (lazy upload). Si se recicla el Bitmap antes del primer
    // frame renderizado el driver GE8300 intenta leer memoria ya liberada,
    // produciendo el marcador negro o corrupción de textura intermitente.
    private var bitmapCoche: Bitmap? = null

    // @Volatile: compartido entre hilo GPS y UI thread
    @Volatile private var ultimoBearing: Float = 0f

    // ── Interpolación del marcador ──────────────────────────────────────────
    private var posDesde: LatLng? = null
    private var animadorMarcador: ValueAnimator? = null
    private var bearingDesde: Float = 0f

    // FIX GE8300: throttle del animador a ~30 fps para reducir llamadas JNI.
    // marker.position y marker.rotation son calls JNI síncronos en el UI thread;
    // en el Cortex-A53 (pipeline in-order) cada JNI tiene coste fijo ~0.5 ms.
    // A 60 fps eso son 60 ms/s de overhead solo en JNI. A 30 fps se reduce a la
    // mitad sin pérdida visual perceptible a la velocidad de un coche.
    private var ultimoFrameMarcador = 0L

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
        // 900 ms deja 100 ms de margen antes del siguiente punto GPS (~1 s).
        private const val DURACION_INTERP_MS    = 900L

        // FIX GE8300: throttle del ValueAnimator a ~30 fps.
        // Reduce llamadas JNI (marker.position + marker.rotation) a la mitad
        // sin pérdida visual perceptible en el hardware objetivo.
        private const val FRAME_MARCADOR_MS     = 32L

        private const val COCHE_ANCHO_PX = 48
        private const val COCHE_ALTO_PX  = 80

        // FIX GE8300: delay entre el inicio del ValueAnimator y el movimiento de
        // cámara para evitar un doble redraw en el mismo frame de vsync.
        private const val DELAY_CAMARA_MS       = 50L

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

        // FIX GE8300: reciclar el bitmap del coche aquí, cuando el mapa ya está
        // destruido y Maps GL no puede hacer más accesos a la textura.
        bitmapCoche?.recycle()
        bitmapCoche = null
        iconoCoche  = null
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

            // FIX GE8300: guardar referencia al bitmap escalado para mantenerlo vivo.
            // NO llamar a scaled.recycle() aquí — ver comentario en bitmapCoche.
            bitmapCoche = scaled
            BitmapDescriptorFactory.fromBitmap(scaled)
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

        val desde      = posDesde ?: destino
        val bearingFin = ultimoBearing

        animadorMarcador?.cancel()

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration     = DURACION_INTERP_MS
            interpolator = LinearInterpolator()

            addUpdateListener { va ->
                // FIX GE8300: throttle a ~30 fps para reducir JNI calls.
                val ahora = SystemClock.uptimeMillis()
                if (ahora - ultimoFrameMarcador < FRAME_MARCADOR_MS) return@addUpdateListener
                ultimoFrameMarcador = ahora

                val t      = va.animatedValue as Float
                val marker = marcadorPosicion ?: return@addUpdateListener

                // Interpolación lineal de lat/lng
                val lat = desde.latitude  + (destino.latitude  - desde.latitude)  * t
                val lng = desde.longitude + (destino.longitude - desde.longitude) * t
                marker.position = LatLng(lat, lng)

                // Interpolación del bearing: camino corto en el círculo
                var delta = bearingFin - bearingDesde
                if (delta > 180f)  delta -= 360f
                if (delta < -180f) delta += 360f
                marker.rotation = bearingDesde + delta * t
            }
        }

        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                posDesde     = destino
                bearingDesde = bearingFin
            }
            override fun onAnimationCancel(animation: android.animation.Animator) {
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
        if (ahora - ultimoMovimientoCamara < INTERVALO_CAMARA_MS) return

        ultimoMovimientoCamara = ahora
        ultimoBearingCamara    = ultimoBearing

        // FIX GE8300: postDelayed de 50 ms para que el primer frame del ValueAnimator
        // ya haya sido procesado antes de que Maps redibuje toda la escena por el
        // cambio de cámara. Evita el doble redraw en el mismo vsync que produce jank.
        uiHandler.postDelayed({ moverCamara(posicion) }, DELAY_CAMARA_MS)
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
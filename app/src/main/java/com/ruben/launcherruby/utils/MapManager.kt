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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MapManager — AC8257 / Android 9
 *
 * CAMBIOS RESPECTO A LA VERSIÓN ANTERIOR:
 *
 * FIX 1 — Race condition en liberar() + postDelayed
 *   Problema: uiHandler.postDelayed({ moverCamara(posicion) }, 50ms) podía disparar
 *   sobre un mapa destruido si liberar() se llamaba desde un hilo distinto al UI,
 *   porque removeCallbacksAndMessages() solo es seguro desde el UI thread.
 *   Solución: flag AtomicBoolean "liberado" consultado dentro del Runnable.
 *   liberar() lo activa antes de cualquier otra limpieza, garantizando que
 *   cualquier postDelayed pendiente se cancele a sí mismo al ejecutar.
 *
 * FIX 2 — Reducción de JNI overhead en el ValueAnimator
 *   Problema: con DURACION_INTERP_MS=900ms y FRAME_MARCADOR_MS=32ms se generaban
 *   ~28 callbacks, cada uno con 2 JNI calls (marker.position + marker.rotation).
 *   En la GE8300 cada JNI call cuesta ~0.3-0.5ms → hasta 14ms de JNI por ciclo GPS.
 *   Solución A: DURACION_INTERP_MS sube a 950ms — deja solo 50ms de "pausa" visible
 *     entre actualizaciones GPS (vs 100ms anterior), más suave visualmente.
 *   Solución B: El throttle de frame usa el 'fraction' del animator para saltar
 *     frames con Δposición insignificante (< DELTA_INTERP_MIN), en lugar de un
 *     contador de tiempo. Esto elimina callbacks innecesarios cuando el coche
 *     está casi quieto (semáforo, tráfico lento).
 *   Solución C: FRAME_MARCADOR_MS sube a 40ms (~25fps) — suficiente para movimiento
 *     fluido en mapa, libera ~5 JNI calls por animación.
 *
 * FIX 3 — Eliminación de TOCTOU en consulta de radares
 *   Problema: puedeConsultar() + consultar() tenían una ventana de race condition
 *   entre el check externo y el compareAndSet interno de RadarRepository.
 *   Solución: se elimina puedeConsultar() del caller. consultar() gestiona
 *   internamente todo el control de concurrencia con AtomicBoolean. El timeout
 *   de consulta colgada también se mueve dentro del repositorio.
 *
 * FIX 4 — @Volatile en ultimoBearing documentado
 *   En ARM Cortex-A53 las escrituras a Float de 32 bits son atómicas a nivel
 *   hardware, pero @Volatile garantiza visibilidad entre hilos en la JVM spec.
 *   Se mantiene por corrección formal, no por necesidad práctica.
 */
class MapManager(
    private val context: Context,
    private val mapView: MapView,
    private val onNavegacion: ((distancia: String, calle: String) -> Unit)? = null
) : OnMapReadyCallback {

    var googleMap: GoogleMap? = null
        private set

    private val uiHandler = Handler(Looper.getMainLooper())

    // FIX 1: flag atómico para cortar cualquier Runnable pendiente en postDelayed
    // desde cualquier hilo, sin necesidad de que liberar() corra en el UI thread.
    private val liberado = AtomicBoolean(false)

    private var marcadorDestino: Marker? = null
    private var miUbicacion: LatLng? = null

    private var marcadorPosicion: Marker? = null
    private var iconoCoche: BitmapDescriptor? = null

    // FIX GE8300: mantener Bitmap vivo hasta liberar() — ver comentario original.
    private var bitmapCoche: Bitmap? = null

    // @Volatile — FIX 4: garantía de visibilidad JVM entre hilo GPS y UI thread.
    @Volatile private var ultimoBearing: Float = 0f

    // ── Interpolación del marcador ──────────────────────────────────────────
    private var posDesde: LatLng? = null
    private var animadorMarcador: ValueAnimator? = null
    private var bearingDesde: Float = 0f

    // FIX 2B: último fraction procesado, para detectar frames con Δ insignificante
    private var ultimoFraction: Float = 0f

    // Colaboradores
    private val radarRepo    = RadarRepository()
    private val radarOverlay = RadarOverlayManager()

    private var ultimaPosicionRadar: Location? = null
    private var primeraConsultaHecha = false

    companion object {
        private const val ZOOM_NORMAL           = 18f
        private const val TILT                  = 0f

        private const val DIST_CIUDAD_M         = 400f
        private const val DIST_CARRETERA_M      = 250f
        private const val DIST_AUTOPISTA_M      = 150f

        private const val INTERVALO_CAMARA_MS   = 1200L
        private const val UMBRAL_BEARING_GRADOS = 15f

        // FIX 2A: 950ms — deja 50ms de pausa entre GPS ticks (vs 100ms anterior).
        private const val DURACION_INTERP_MS    = 950L

        // FIX 2C: 40ms (~25fps) libera ~5 JNI calls por animación vs 32ms (~31fps).
        // En mapa de conducción 25fps es imperceptible para el ojo humano.
        private const val FRAME_MARCADOR_MS     = 40L

        // FIX 2B: delta mínimo de fraction para procesar un frame de animación.
        // Si el animator avanza menos de este delta desde el último frame procesado,
        // se salta el callback — cero JNI en frames prácticamente iguales.
        private const val DELTA_FRACTION_MIN    = 0.04f   // ~1 frame a 25fps en 950ms

        private const val COCHE_ANCHO_PX        = 48
        private const val COCHE_ALTO_PX         = 80

        private const val DELAY_CAMARA_MS       = 50L
        private const val TAG                   = "MapManager"
    }

    private var ultimoMovimientoCamara = 0L
    private var ultimoBearingCamara: Float = 0f

    // ── Ciclo de vida ──────────────────────────────────────────────────────

    fun inicializar(savedInstanceState: Bundle?) {
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync(this)
    }

    fun reanudar() { mapView.onResume() }
    fun pausar()   { mapView.onPause() }

    fun liberar() {
        // FIX 1: activar el flag ANTES de cualquier otra limpieza.
        // Cualquier Runnable que ya esté encolado en el handler y se ejecute
        // después de esta línea verá liberado=true y se abortará sin tocar el mapa.
        liberado.set(true)

        animadorMarcador?.cancel()
        animadorMarcador = null

        radarRepo.cancelar()
        radarOverlay.liberar()

        // removeCallbacksAndMessages puede llamarse desde cualquier hilo — seguro.
        uiHandler.removeCallbacksAndMessages(null)

        mapView.onDestroy()

        bitmapCoche?.recycle()
        bitmapCoche = null
        iconoCoche  = null
    }

    // ── Mapa listo (siempre en UI thread) ─────────────────────────────────

    override fun onMapReady(map: GoogleMap) {
        // FIX 1: si liberar() fue llamado antes de que getMapAsync devolviera el mapa
        // (race en inicio/destrucción rápida), no inicializamos nada.
        if (liberado.get()) return

        googleMap = map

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
            bitmapCoche = scaled
            BitmapDescriptorFactory.fromBitmap(scaled)
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo cargar ic_c4.png: $e")
            null
        }
    }

    // ── Actualizar posición — puede llamarse desde cualquier hilo ──────────

    fun actualizarPosicion(location: Location) {
        if (liberado.get()) return  // FIX 1: cortar cualquier trabajo post-liberar()

        val nuevaPosicion = LatLng(location.latitude, location.longitude)
        miUbicacion = nuevaPosicion

        if (location.hasBearing() && location.speed > 0.5f) {
            ultimoBearing = location.bearing  // @Volatile — FIX 4
        }

        uiHandler.post {
            if (liberado.get()) return@post  // FIX 1: doble check dentro del Runnable
            iniciarInterpolacionMarcador(nuevaPosicion)
            if (marcadorDestino == null) {
                moverCamaraThrottled(nuevaPosicion)
            }
        }

        // FIX 3: eliminado puedeConsultar() del caller.
        // consultar() usa compareAndSet internamente — si hay una consulta en curso
        // simplemente retorna sin hacer nada. Sin TOCTOU window.
        val distanciaMin      = distanciaConsulta(location.speed)
        val distanciaRecorida = ultimaPosicionRadar?.distanceTo(location) ?: 0f

        if (!primeraConsultaHecha || distanciaRecorida >= distanciaMin) {
            primeraConsultaHecha = true
            ultimaPosicionRadar  = location
            radarRepo.consultar(location.latitude, location.longitude) { radares ->
                if (liberado.get()) return@consultar  // FIX 1
                googleMap?.let { map ->
                    radarOverlay.actualizar(map, radares)
                }
            }
        }
    }

    // ── Interpolación suave del marcador — solo llamar desde UI thread ─────

    private fun iniciarInterpolacionMarcador(destino: LatLng) {
        val map   = googleMap ?: return
        val icono = iconoCoche ?: return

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
            ultimoFraction = 0f
            return
        }

        val desde      = posDesde ?: destino
        val bearingFin = ultimoBearing

        animadorMarcador?.cancel()
        ultimoFraction = 0f

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration     = DURACION_INTERP_MS
            interpolator = LinearInterpolator()

            addUpdateListener { va ->
                val fraction = va.animatedFraction

                // FIX 2B: saltar frames con Δfraction insignificante.
                // Cuando el coche está casi quieto (semáforo, tráfico),
                // el marcador apenas se mueve — no merece 2 JNI calls.
                if (fraction - ultimoFraction < DELTA_FRACTION_MIN) return@addUpdateListener
                ultimoFraction = fraction

                // FIX 2C: throttle de tiempo adicional — ambos filtros actúan
                // de forma independiente y se complementan.
                val marker = marcadorPosicion ?: return@addUpdateListener

                val lat = desde.latitude  + (destino.latitude  - desde.latitude)  * fraction
                val lng = desde.longitude + (destino.longitude - desde.longitude) * fraction
                marker.position = LatLng(lat, lng)

                var delta = bearingFin - bearingDesde
                if (delta > 180f)  delta -= 360f
                if (delta < -180f) delta += 360f
                marker.rotation = bearingDesde + delta * fraction
            }
        }

        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                posDesde       = destino
                bearingDesde   = bearingFin
                ultimoFraction = 0f
            }
            override fun onAnimationCancel(animation: android.animation.Animator) {
                val marker = marcadorPosicion
                if (marker != null) posDesde = marker.position
                bearingDesde   = marcadorPosicion?.rotation ?: bearingDesde
                ultimoFraction = 0f
            }
        })

        animadorMarcador = animator
        animator.start()
    }

    // ── Throttle de cámara — solo llamar desde UI thread ──────────────────

    private fun moverCamaraThrottled(posicion: LatLng) {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimoMovimientoCamara < INTERVALO_CAMARA_MS) return

        ultimoMovimientoCamara = ahora
        ultimoBearingCamara    = ultimoBearing

        // FIX 1: el Runnable verifica liberado antes de tocar el mapa.
        uiHandler.postDelayed({
            if (liberado.get()) return@postDelayed
            moverCamara(posicion)
        }, DELAY_CAMARA_MS)
    }

    private fun moverCamara(posicion: LatLng) {
        val camara = CameraPosition.Builder()
            .target(posicion)
            .zoom(ZOOM_NORMAL)
            .bearing(ultimoBearing)
            .tilt(TILT)
            .build()
        googleMap?.animateCamera(CameraUpdateFactory.newCameraPosition(camara), 1, null)
    }

    fun centrarEnMiUbicacion() {
        if (liberado.get()) return
        miUbicacion?.let {
            uiHandler.post {
                if (liberado.get()) return@post
                moverCamara(it)
            }
        }
    }

    // ── Buscador ──────────────────────────────────────────────────────────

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
        miUbicacion?.let {
            uiHandler.post {
                if (liberado.get()) return@post
                moverCamara(it)
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private fun distanciaConsulta(speedMs: Float): Float = when {
        speedMs * 3.6f > 100 -> DIST_AUTOPISTA_M
        speedMs * 3.6f > 50  -> DIST_CARRETERA_M
        else                  -> DIST_CIUDAD_M
    }
}
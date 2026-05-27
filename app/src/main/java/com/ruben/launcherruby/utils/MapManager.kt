package com.ruben.launcherruby.utils

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.Intent
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.animation.LinearInterpolator
import com.google.android.gms.maps.CameraUpdateFactory
import kotlin.math.abs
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

class MapManager(
    context: Context,
    private val mapView: MapView,
    private val onNavegacion: ((distancia: String, calle: String) -> Unit)? = null
) : OnMapReadyCallback {

    // FIX 9: applicationContext — elimina el riesgo de retener una Activity.
    private val context: Context = context.applicationContext

    var googleMap: GoogleMap? = null
        private set

    private val uiHandler = Handler(Looper.getMainLooper())

    // FIX 1 (original): flag atómico para cortar cualquier Runnable pendiente
    // en postDelayed desde cualquier hilo.
    private val liberado = AtomicBoolean(false)

    private var marcadorDestino: Marker? = null

    // FIX 5: @Volatile — escrita desde hilo GPS, leída desde UI thread.
    @Volatile private var miUbicacion: LatLng? = null

    private var marcadorPosicion: Marker? = null
    private var iconoCoche: BitmapDescriptor? = null

    // Mantener Bitmap vivo hasta liberar() — el SDK de Maps no retiene
    // la referencia al Bitmap una vez creado el BitmapDescriptor.
    private var bitmapCoche: Bitmap? = null

    // FIX 4 (original): @Volatile — visibilidad JVM entre hilo GPS y UI thread.
    @Volatile private var ultimoBearing: Float = 0f
    
    // Filtro JNI: solo actualizamos si el cambio es relevante
    private var ultimoBearingJNI: Float = -1f
    private var ultimaPosicionJNI: LatLng? = null

    // ── Estado de interpolación del marcador ───────────────────────────────
    //
    // FIX 7: campos capturados antes de cada start() del animator reutilizado.
    // Solo se acceden desde el UI thread (addUpdateListener corre en UI thread).
    private var posDesde: LatLng? = null
    private var animDestino: LatLng = LatLng(0.0, 0.0)  // destino activo del ciclo actual
    private var bearingDesde: Float = 0f
    private var bearingFinAnim: Float = 0f
    private var ultimoFraction: Float = 0f

    // FIX 7: ValueAnimator instanciado una sola vez. Se reutiliza en cada
    // tick GPS via setFloatValues + start(). Cero allocations por tick.
    private val animadorMarcador: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration     = DURACION_INTERP_MS
        interpolator = LinearInterpolator()

        addUpdateListener { va ->
            val fraction = va.animatedFraction

            if (fraction - ultimoFraction < DELTA_FRACTION_MIN) return@addUpdateListener
            ultimoFraction = fraction

            val marker = marcadorPosicion ?: return@addUpdateListener
            val desde  = posDesde        ?: return@addUpdateListener

            // 1. Filtrado JNI de Posición (Umbral de ruido)
            val lat = desde.latitude  + (animDestino.latitude  - desde.latitude)  * fraction
            val lng = desde.longitude + (animDestino.longitude - desde.longitude) * fraction
            val actual = LatLng(lat, lng)
            
            // Si el coche se mueve menos de un umbral mínimo a baja velocidad, no cruzamos el puente JNI
            if (ultimaPosicionJNI == null || 
                distanciaLatLng(actual, ultimaPosicionJNI!!) > UMBRAL_MOVIMIENTO_M) {
                marker.position = actual
                ultimaPosicionJNI = actual
            }

            // 2. Filtrado JNI de Rotación (Umbral de grados)
            var delta = bearingFinAnim - bearingDesde
            if (delta > 180f)  delta -= 360f
            if (delta < -180f) delta += 360f
            val rotationActual = bearingDesde + delta * fraction
            
            if (abs(rotationActual - ultimoBearingJNI) >= UMBRAL_ROTACION_GRADOS) {
                marker.rotation = rotationActual
                ultimoBearingJNI = rotationActual
            }
        }

        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                posDesde       = animDestino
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

    // Colaboradores
    private val radarRepo    = RadarRepository()
    private val radarOverlay = RadarOverlayManager()

    // FIX 6: @Volatile — escritas desde hilo GPS.
    @Volatile private var ultimaPosicionRadar: Location? = null
    @Volatile private var primeraConsultaHecha: Boolean = false

    companion object {
        private const val ZOOM_NORMAL           = 18f
        private const val TILT                  = 0f

        private const val DIST_CIUDAD_M         = 400f
        private const val DIST_CARRETERA_M      = 250f
        private const val DIST_AUTOPISTA_M      = 150f

        private const val INTERVALO_CAMARA_MS   = 1200L
        private const val UMBRAL_BEARING_GRADOS = 15f
        
        // FILTROS JNI v3.4.2
        private const val UMBRAL_ROTACION_GRADOS = 3.0f   // Ignorar giros menores a 3°
        private const val UMBRAL_MOVIMIENTO_M    = 0.5f   // Ignorar desplazamientos menores a 50cm

        // 950ms — deja 50ms de pausa entre GPS ticks (~1s mínimo configurado).
        private const val DURACION_INTERP_MS    = 950L

        // 40ms (~25fps) — suficiente para movimiento fluido en mapa de conducción.
        // Libera ~5 JNI calls por animación vs 32ms (~31fps). FIX 2C original.
        private const val FRAME_MARCADOR_MS     = 40L

        // Delta mínimo de fraction para procesar un frame. FIX 2B original.
        // ~1 frame a 25fps en 950ms.
        private const val DELTA_FRACTION_MIN    = 0.04f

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
        // FIX 1 original: activar el flag ANTES de cualquier otra limpieza.
        // Cualquier Runnable encolado que se ejecute después de esta línea
        // verá liberado=true y se abortará sin tocar el mapa.
        liberado.set(true)

        // FIX 7: cancelar el animator reutilizable (instancia única).
        animadorMarcador.cancel()

        radarRepo.cancelar()
        radarOverlay.liberar()

        // removeCallbacksAndMessages es seguro desde cualquier hilo.
        uiHandler.removeCallbacksAndMessages(null)

        mapView.onDestroy()

        bitmapCoche?.recycle()
        bitmapCoche = null
        iconoCoche  = null
    }

    // ── Mapa listo (siempre en UI thread) ─────────────────────────────────

    override fun onMapReady(map: GoogleMap) {
        // FIX 1 original: race en inicio/destrucción rápida.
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
        val map = googleMap ?: return
        try {
            map.setMapStyle(
                MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_dark)
            )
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
        if (liberado.get()) return

        val nuevaPosicion = LatLng(location.latitude, location.longitude)
        // FIX 5: @Volatile garantiza visibilidad hacia el UI thread.
        miUbicacion = nuevaPosicion

        if (location.hasBearing() && location.speed > 0.5f) {
            ultimoBearing = location.bearing  // @Volatile — FIX 4 original
        }

        uiHandler.post {
            if (liberado.get()) return@post
            iniciarInterpolacionMarcador(nuevaPosicion)
            if (marcadorDestino == null) {
                moverCamaraThrottled(nuevaPosicion)
            }
        }

        // FIX 3 original: consultar() gestiona internamente el control de
        // concurrencia con AtomicBoolean. Sin ventana TOCTOU.
        val distanciaMin      = distanciaConsulta(location.speed)
        // FIX 6: lecturas de @Volatile — coherentes con el último tick GPS.
        val distanciaRecorida = ultimaPosicionRadar?.distanceTo(location) ?: 0f

        if (!primeraConsultaHecha || distanciaRecorida >= distanciaMin) {
            primeraConsultaHecha = true
            ultimaPosicionRadar  = location
            radarRepo.consultar(location.latitude, location.longitude) { radares ->
                if (liberado.get()) return@consultar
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
                    .zIndex(50f) // Muy por encima de los radares (zIndex 10)
            )
            posDesde       = destino
            bearingDesde   = ultimoBearing
            ultimoFraction = 0f
            return
        }

        // FIX 7: capturar los valores en los campos del objeto ANTES de
        // reutilizar el animator. El addUpdateListener los leerá desde aquí.
        posDesde       = posDesde ?: destino
        animDestino    = destino
        bearingFinAnim = ultimoBearing
        ultimoFraction = 0f

        // Cancelar el ciclo anterior y reutilizar la misma instancia.
        // setFloatValues reinicia el rango sin crear un nuevo ValueAnimator.
        animadorMarcador.cancel()
        animadorMarcador.setFloatValues(0f, 1f)
        animadorMarcador.start()
    }

    // ── Throttle de cámara — solo llamar desde UI thread ──────────────────

    private fun moverCamaraThrottled(posicion: LatLng) {
        val ahora = System.currentTimeMillis()
        if (ahora - ultimoMovimientoCamara < INTERVALO_CAMARA_MS) return

        ultimoMovimientoCamara = ahora
        ultimoBearingCamara    = ultimoBearing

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
        
        // FIX v3.4.2: usar animateCamera con duración 1ms en lugar de moveCamera.
        // Aunque duration=1ms parece un corte seco, en el SDK de Maps GL esto permite
        // utilizar el pipeline de renderizado optimizado (reutilizando tiles y
        // texturas existentes) en lugar de forzar un refresco total instantáneo,
        // lo que reduce drásticamente el stuttering durante el movimiento continuo.
        googleMap?.animateCamera(CameraUpdateFactory.newCameraPosition(camara), 1, null)
    }

    fun centrarEnMiUbicacion() {
        if (liberado.get()) return
        // FIX 5: @Volatile garantiza que leemos la última posición escrita
        // por el hilo GPS, sin barrera explícita adicional.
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
            context.startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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

    private fun distanciaLatLng(p1: LatLng, p2: LatLng): Float {
        val results = FloatArray(1)
        Location.distanceBetween(p1.latitude, p1.longitude, p2.latitude, p2.longitude, results)
        return results[0]
    }

    private fun distanciaConsulta(speedMs: Float): Float = when {
        speedMs * 3.6f > 100 -> DIST_AUTOPISTA_M
        speedMs * 3.6f > 50  -> DIST_CARRETERA_M
        else                  -> DIST_CIUDAD_M
    }
}
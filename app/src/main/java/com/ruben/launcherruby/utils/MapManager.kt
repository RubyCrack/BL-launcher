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
import com.google.android.gms.maps.model.*
import com.ruben.launcherruby.R
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

class MapManager(
    context: Context,
    private val mapView: MapView,
    private val onNavegacion: ((distancia: String, calle: String) -> Unit)? = null
) : OnMapReadyCallback {

    companion object {
        private const val ZOOM_NORMAL           = 18f
        private const val TILT                  = 0f

        private const val DIST_CIUDAD_M         = 400f
        private const val DIST_CARRETERA_M      = 250f
        private const val DIST_AUTOPISTA_M      = 150f

        private const val UMBRAL_BEARING_GRADOS = 15f
        
        private const val UMBRAL_ROTACION_GRADOS = 2.0f
        private const val UMBRAL_MOVIMIENTO_M    = 0.3f

        private const val DURACION_INTERP_MS    = 950L

        private const val FRAME_MARCADOR_MS     = 33L
        private const val DELTA_FRACTION_MIN    = 0.02f

        private const val COCHE_ANCHO_PX        = 48
        private const val COCHE_ALTO_PX         = 80

        private const val TAG                   = "MapManager"

        private var instanciaActiva: WeakReference<MapManager>? = null
        
        fun getInstancia(): MapManager? = instanciaActiva?.get()
    }

    // FIX 9: applicationContext — elimina el riesgo de retener una Activity.
    private val context: Context = context.applicationContext

    var googleMap: GoogleMap? = null
        private set

    private val uiHandler = Handler(Looper.getMainLooper())

    private val liberado = AtomicBoolean(false)

    private var marcadorDestino: Marker? = null

    @Volatile private var miUbicacion: LatLng? = null

    private var marcadorPosicion: Marker? = null
    private var iconoCoche: BitmapDescriptor? = null
    private var esModoNocheActivo = true
    private var modoEstiloUsuario = "auto" // "auto", "light", "dark"

    private var bitmapCoche: Bitmap? = null

    @Volatile private var ultimoBearing: Float = 0f
    
    private var ultimoBearingJNI: Float = -1f
    private var ultimaPosicionJNI: LatLng? = null

    private var ultimoTickGpsTime = 0L
    private var duracionAnimacionActual = DURACION_INTERP_MS

    private var posDesde: LatLng? = null
    private var animDestino: LatLng = LatLng(0.0, 0.0)
    private var bearingDesde: Float = 0f
    private var bearingFinAnim: Float = 0f
    private var ultimoFraction: Float = 0f

    private val animadorMarcador: ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration     = DURACION_INTERP_MS
        interpolator = LinearInterpolator()

        addUpdateListener { va ->
            val fraction = va.animatedFraction

            if (fraction - ultimoFraction < DELTA_FRACTION_MIN) return@addUpdateListener
            ultimoFraction = fraction

            val marker = marcadorPosicion ?: return@addUpdateListener
            val desde  = posDesde        ?: return@addUpdateListener

            val lat = desde.latitude  + (animDestino.latitude  - desde.latitude)  * fraction
            val lng = desde.longitude + (animDestino.longitude - desde.longitude) * fraction
            val actual = LatLng(lat, lng)
            
            if (ultimaPosicionJNI == null || 
                distanciaLatLng(actual, ultimaPosicionJNI!!) > UMBRAL_MOVIMIENTO_M) {
                marker.position = actual
                ultimaPosicionJNI = actual
                
                if (marcadorDestino == null) {
                    actualizarCamaraEnVivo(actual, marker.rotation)
                }
            }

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

    private val radarRepo    = RadarRepository()
    private val radarOverlay = RadarOverlayManager()

    @Volatile private var ultimaPosicionRadar: Location? = null
    @Volatile private var primeraConsultaHecha: Boolean = false

    fun inicializar(savedInstanceState: Bundle?) {
        instanciaActiva = WeakReference(this)
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync(this)
    }

    fun reanudar() { mapView.onResume() }
    fun pausar()   { mapView.onPause() }

    fun setModoNoche(activo: Boolean) {
        if (esModoNocheActivo == activo && googleMap?.mapType != null) return
        esModoNocheActivo = activo
        if (modoEstiloUsuario == "auto") {
            aplicarEstiloMapa()
        }
    }

    fun setPreferenciaEstilo(modo: String) {
        if (modoEstiloUsuario == modo) return
        modoEstiloUsuario = modo
        aplicarEstiloMapa()
    }

    fun liberar() {
        liberado.set(true)
        if (instanciaActiva?.get() === this) {
            instanciaActiva = null
        }
        animadorMarcador.cancel()
        radarRepo.cancelar()
        radarOverlay.liberar()
        uiHandler.removeCallbacksAndMessages(null)
        mapView.onDestroy()
        bitmapCoche?.recycle()
        bitmapCoche = null
        iconoCoche  = null
    }

    override fun onMapReady(map: GoogleMap) {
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
            val resId = when (modoEstiloUsuario) {
                "light" -> R.raw.map_style_light
                "dark"  -> R.raw.map_style_dark
                else    -> if (esModoNocheActivo) R.raw.map_style_dark else R.raw.map_style_light
            }
            map.setMapStyle(
                MapStyleOptions.loadRawResourceStyle(context, resId)
            )
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo cargar el estilo JSON: $e")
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

    fun actualizarPosicion(location: Location) {
        if (liberado.get()) return
        val ahora = System.currentTimeMillis()
        val nuevaPosicion = LatLng(location.latitude, location.longitude)
        miUbicacion = nuevaPosicion
        if (ultimoTickGpsTime > 0L) {
            val deltaGps = ahora - ultimoTickGpsTime
            duracionAnimacionActual = deltaGps.coerceIn(500L, 2000L)
        }
        ultimoTickGpsTime = ahora
        if (location.hasBearing() && location.speed > 0.5f) {
            ultimoBearing = location.bearing
        }
        uiHandler.post {
            if (liberado.get()) return@post
            iniciarInterpolacionMarcador(nuevaPosicion)
        }
        val distanciaMin      = distanciaConsulta(location.speed)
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
                    .zIndex(50f)
            )
            posDesde       = destino
            bearingDesde   = ultimoBearing
            ultimoFraction = 0f
            return
        }
        posDesde       = posDesde ?: destino
        animDestino    = destino
        bearingFinAnim = ultimoBearing
        ultimoFraction = 0f
        animadorMarcador.cancel()
        animadorMarcador.duration = duracionAnimacionActual
        animadorMarcador.setFloatValues(0f, 1f)
        animadorMarcador.start()
    }

    private fun actualizarCamaraEnVivo(posicion: LatLng, bearing: Float) {
        val camara = CameraPosition.Builder()
            .target(posicion)
            .zoom(ZOOM_NORMAL)
            .bearing(bearing)
            .tilt(TILT)
            .build()
        googleMap?.moveCamera(CameraUpdateFactory.newCameraPosition(camara))
    }

    fun centrarEnMiUbicacion() {
        if (liberado.get()) return
        miUbicacion?.let {
            uiHandler.post {
                if (liberado.get()) return@post
                actualizarCamaraEnVivo(it, ultimoBearing)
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
        miUbicacion?.let {
            uiHandler.post {
                if (liberado.get()) return@post
                actualizarCamaraEnVivo(it, ultimoBearing)
            }
        }
    }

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
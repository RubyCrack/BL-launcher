package com.ruben.launcherruby.utils

import android.content.Context
import android.content.SharedPreferences
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.OnMapReadyCallback
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import com.ruben.launcherruby.R // <--- ASEGÚRATE DE QUE ESTO ESTÉ BIEN IMPORTADO
import java.util.Locale

class MapManager(
    private val context: Context,
    private val mapView: MapView,
    private val prefs: SharedPreferences
) : OnMapReadyCallback {

    var googleMap: GoogleMap? = null
        private set
    private var marcadorDestino: Marker? = null
    private var miUbicacion: LatLng? = null

    interface BusquedaListener {
        fun onResultadoEncontrado(nombre: String)
        fun onSinResultados()
        fun onErrorBusqueda()
    }

    // ── Ciclo de vida que llama HomeActivity ──
    fun inicializar() {
        mapView.onCreate(null)
        mapView.getMapAsync(this)
    }

    fun reanudar() { mapView.onResume() }
    fun pausar() { mapView.onPause() }
    fun liberar() { mapView.onDestroy() }

    // ── ESTA ES LA FUNCIÓN ÚNICA (FUSIONADA) ──
    override fun onMapReady(map: GoogleMap) {
        this.googleMap = map

        // 1. Configuramos la interfaz limpia
        googleMap?.uiSettings?.isCompassEnabled = false
        googleMap?.uiSettings?.isMapToolbarEnabled = false
        googleMap?.uiSettings?.isZoomControlsEnabled = false

        // 2. Aplicamos el estilo oscuro de Vivid
        aplicarEstiloMapa()

        Log.d("MapManager", "Google Maps listo y con estilo aplicado")
    }

    private fun aplicarEstiloMapa() {
        try {
            val exito = googleMap?.setMapStyle(
                MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_dark)
            )
            if (exito == false) {
                Log.e("MapManager", "Error al aplicar el estilo JSON.")
            }
        } catch (e: Exception) {
            Log.e("MapManager", "No se pudo encontrar el archivo de estilo. Error: $e")
        }
    }

    // ── Actualizar posición del coche ──
    fun actualizarPosicion(location: Location) {
        val nuevaPosicion = LatLng(location.latitude, location.longitude)
        miUbicacion = nuevaPosicion

        // Si no hay un destino marcado, la cámara sigue al coche
        if (marcadorDestino == null) {
            googleMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(nuevaPosicion, 17f))
        }
    }

    // ── Buscador y Chinchetas ──
    fun buscar(consulta: String, listener: BusquedaListener) {
        Thread {
            try {
                val geocoder = Geocoder(context, Locale.getDefault())
                val resultados: MutableList<Address>? = geocoder.getFromLocationName(consulta, 1)

                Handler(Looper.getMainLooper()).post {
                    if (!resultados.isNullOrEmpty()) {
                        val destino = resultados[0]
                        val destinoLatLng = LatLng(destino.latitude, destino.longitude)
                        val nombreSitio = destino.featureName ?: destino.locality ?: consulta

                        marcadorDestino?.remove()
                        marcadorDestino = googleMap?.addMarker(
                            MarkerOptions()
                                .position(destinoLatLng)
                                .title(nombreSitio)
                        )

                        googleMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(destinoLatLng, 15f))
                        listener.onResultadoEncontrado(nombreSitio)
                    } else {
                        listener.onSinResultados()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                Handler(Looper.getMainLooper()).post { listener.onErrorBusqueda() }
            }
        }.start()
    }

    fun limpiarBusqueda() {
        marcadorDestino?.remove()
        marcadorDestino = null

        miUbicacion?.let {
            googleMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 17f))
        }
    }

}
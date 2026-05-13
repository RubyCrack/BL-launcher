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
import android.content.Intent
import android.net.Uri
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

        googleMap?.isTrafficEnabled = true  // verde en carreteras igual que Bibid

        // Marcador azul de posición (requiere permiso ya concedido)
        try {
            googleMap?.isMyLocationEnabled = true
            googleMap?.uiSettings?.isMyLocationButtonEnabled = false // tú tienes tu propio botón
        } catch (e: SecurityException) {
            Log.e("MapManager", "Permiso ubicación no concedido")
        }

        aplicarEstiloMapa()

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
    fun buscar(consulta: String) {
        try {
            val uri = Uri.parse("geo:0,0?q=${Uri.encode(consulta)}")
            val intent = Intent(Intent.ACTION_VIEW, uri)
            intent.setPackage("com.google.android.apps.maps")

            // Si no tiene Google Maps instalado, abre cualquier app de mapas
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
            } else {
                val intentGenerico = Intent(Intent.ACTION_VIEW, uri)
                context.startActivity(intentGenerico)
            }
        } catch (e: Exception) {
            Log.e("MapManager", "Error abriendo Maps: $e")
        }
    }

    fun limpiarBusqueda() {
        marcadorDestino?.remove()
        marcadorDestino = null

        miUbicacion?.let {
            googleMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 17f))
        }
    }

    fun centrarEnMiUbicacion() {
        miUbicacion?.let {
            googleMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(it, 17f))
        }
    }

}
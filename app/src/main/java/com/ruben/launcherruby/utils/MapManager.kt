package com.ruben.launcherruby.utils

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.location.Location
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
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
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class MapManager(
    private val context: Context,
    private val mapView: MapView,
    private val prefs: SharedPreferences,
    private val onNavegacion: ((distancia: String, calle: String) -> Unit)? = null
) : OnMapReadyCallback {

    var googleMap: GoogleMap? = null
        private set

    private var marcadorDestino: Marker? = null
    private var miUbicacion: LatLng? = null
    private var estaNavegando = false
    private var ultimoBearing: Float = 0f

    // ── Radares ──
    private val radaresCargados = mutableMapOf<Long, Marker>()
    private var ultimaPosicionRadar: Location? = null
    @Volatile private var consultaEnCurso = false
    @Volatile private var timestampUltimaConsulta = 0L

    // Handler principal para postDelayed de marcadores
    // Lo guardamos para poder cancelar todos los callbacks en liberar()
    private val handlerMarcadores = Handler(Looper.getMainLooper())
    private val callbacksMarcadores = mutableListOf<Runnable>()

    // Icono cacheado: se crea una sola vez y se reutiliza
    private val iconoRadar: BitmapDescriptor by lazy { crearIconoRadar() }

    // OkHttpClient compartido — una sola instancia, con pool de conexiones
    private val clienteHttp = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        // Reutilizar conexión TCP con Overpass para reducir latencia en consultas repetidas
        .retryOnConnectionFailure(false) // no reintentar: si falla, la siguiente posición ya reintentará
        .build()

    // Llamada HTTP activa — guardamos referencia para poder cancelarla en liberar()
    private var llamadaActiva: Call? = null

    companion object {
        private const val ZOOM_NORMAL         = 18f
        private const val TILT                = 0f
        private const val RADIO_RADAR_METROS  = 1000

        private const val DIST_CIUDAD_M       = 400f   // < 50 km/h
        private const val DIST_CARRETERA_M    = 250f   // 50–100 km/h
        private const val DIST_AUTOPISTA_M    = 150f   // > 100 km/h

        // Si la consulta lleva más de este tiempo, se considera colgada y se desbloquea
        private const val TIMEOUT_CONSULTA_MS = 15_000L

        // Separación entre addMarker consecutivos para no saturar el UI thread
        private const val MS_ENTRE_MARCADORES = 32L    // ~2 frames a 60fps
    }

    // ── Distancia mínima de re-consulta según velocidad ──
    private fun distanciaConsulta(speedMs: Float): Float = when {
        speedMs * 3.6f > 100 -> DIST_AUTOPISTA_M
        speedMs * 3.6f > 50  -> DIST_CARRETERA_M
        else                  -> DIST_CIUDAD_M
    }

    // ── Guarda si la consulta está bloqueada de verdad o simplemente colgada ──
    private fun puedeConsultar(): Boolean {
        if (!consultaEnCurso) return true
        val tiempoTranscurrido = System.currentTimeMillis() - timestampUltimaConsulta
        if (tiempoTranscurrido > TIMEOUT_CONSULTA_MS) {
            Log.w("MapManager", "Consulta Overpass colgada (${tiempoTranscurrido}ms), desbloqueando")
            llamadaActiva?.cancel()   // cancelar la llamada HTTP si sigue viva
            llamadaActiva = null
            consultaEnCurso = false
            return true
        }
        return false
    }

    // ── Ciclo de vida ──
    fun inicializar(savedInstanceState: android.os.Bundle?) {
        mapView.onCreate(savedInstanceState)
        mapView.getMapAsync(this)
    }

    fun reanudar() { mapView.onResume() }
    fun pausar()   { mapView.onPause() }

    fun liberar() {
        // 1. Cancelar llamada HTTP en vuelo
        llamadaActiva?.cancel()
        llamadaActiva = null

        // 2. Cancelar todos los postDelayed de marcadores pendientes
        callbacksMarcadores.forEach { handlerMarcadores.removeCallbacks(it) }
        callbacksMarcadores.clear()

        // 3. Limpiar marcadores del mapa
        radaresCargados.values.forEach { it.remove() }
        radaresCargados.clear()

        mapView.onDestroy()
    }

    // ── Mapa listo ──
    override fun onMapReady(map: GoogleMap) {
        googleMap = map

        map.uiSettings.isCompassEnabled      = false
        map.uiSettings.isMapToolbarEnabled   = false
        map.uiSettings.isZoomControlsEnabled = false
        map.isTrafficEnabled                 = false   // costoso en hardware limitado

        try {
            map.isMyLocationEnabled = true
            map.uiSettings.isMyLocationButtonEnabled = false
        } catch (e: SecurityException) {
            Log.e("MapManager", "Permiso ubicación no concedido")
        }

        aplicarEstiloMapa()
    }

    private fun aplicarEstiloMapa() {
        try {
            val ok = googleMap?.setMapStyle(
                MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_dark)
            )
            if (ok == false) Log.e("MapManager", "Error al aplicar el estilo JSON.")
        } catch (e: Exception) {
            Log.e("MapManager", "No se pudo cargar el estilo: $e")
        }
    }

    // ── Actualizar posición ──
    fun actualizarPosicion(location: Location) {
        val nuevaPosicion = LatLng(location.latitude, location.longitude)
        miUbicacion = nuevaPosicion

        if (location.hasBearing() && location.speed > 0.5f) {
            ultimoBearing = location.bearing
        }

        if (marcadorDestino == null) {
            moverCamara(nuevaPosicion)
        }

        // Consultar radares con protección anti-bloqueo
        if (puedeConsultar()) {
            val distanciaMin      = distanciaConsulta(location.speed)
            val distanciaRecorida = ultimaPosicionRadar?.distanceTo(location) ?: Float.MAX_VALUE

            if (distanciaRecorida >= distanciaMin) {
                ultimaPosicionRadar       = location
                timestampUltimaConsulta   = System.currentTimeMillis()
                consultarRadares(location.latitude, location.longitude)
            }
        }
    }

    // Data class para los datos de radar — usada en consulta y diff
    private data class RadarInfoInterno(
        val id: Long,
        val posicion: LatLng,
        val titulo: String
    )

    // ── Radares: consulta Overpass API con diff incremental ──
    // ── Radares: consulta Overpass API con diff incremental ──
    private fun consultarRadares(lat: Double, lng: Double) {
        consultaEnCurso = true

        val query = """
            [out:json][timeout:10];
            (
              node["highway"="speed_camera"](around:$RADIO_RADAR_METROS,$lat,$lng);
              node["enforcement"="maxspeed"](around:$RADIO_RADAR_METROS,$lat,$lng);
              node["man_made"="surveillance"]["surveillance:type"="camera"](around:$RADIO_RADAR_METROS,$lat,$lng);
            );
            out body;
        """.trimIndent()

        val request = Request.Builder()
            .url("https://overpass-api.de/api/interpreter")
            .post(query.toRequestBody("text/plain".toMediaType()))
            .build()

        llamadaActiva = clienteHttp.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: java.io.IOException) {
                    if (!call.isCanceled()) Log.e("MapManager", "Error consultando radares: $e")
                    consultaEnCurso = false
                    llamadaActiva = null
                }

                override fun onResponse(call: Call, response: Response) {
                    val cuerpo = response.body?.string() ?: run {
                        consultaEnCurso = false
                        llamadaActiva = null
                        return
                    }
                    response.close()

                    try {
                        val elementos = JSONObject(cuerpo).getJSONArray("elements")

                        val nuevos = (0 until elementos.length()).map { i ->
                            val nodo   = elementos.getJSONObject(i)
                            val tags   = nodo.optJSONObject("tags")
                            val velMax = tags?.optString("maxspeed", "") ?: ""
                            RadarInfoInterno(
                                id       = nodo.getLong("id"),
                                posicion = LatLng(nodo.getDouble("lat"), nodo.getDouble("lon")),
                                titulo   = if (velMax.isNotEmpty()) "Radar · $velMax km/h" else "Radar"
                            )
                        }

                        // FIX #10: Usar el handler de la clase, que se cancela seguro en liberar()
                        val runnable = Runnable {
                            if (googleMap != null) {
                                aplicarDiffRadares(nuevos.associate { it.id to it })
                            }
                            llamadaActiva = null
                            consultaEnCurso = false
                        }
                        callbacksMarcadores.add(runnable)
                        handlerMarcadores.post(runnable)

                    } catch (e: Exception) {
                        consultaEnCurso = false
                        llamadaActiva = null
                        Log.e("MapManager", "Error parseando radares: $e")
                    }
                }
            })
        }
    }

    // ── Diff incremental de radares con añadido escalonado ──
    private fun aplicarDiffRadares(nuevos: Map<Long, RadarInfoInterno>) {
        // 1. Eliminar los que ya no están en radio
        val idsEliminar = radaresCargados.keys.filter { it !in nuevos }
        idsEliminar.forEach { id ->
            radaresCargados[id]?.remove()
            radaresCargados.remove(id)
        }

        // 2. Identificar los realmente nuevos (no duplicados)
        val nuevosAañadir = nuevos
            .filter { (id, _) -> id !in radaresCargados }
            .values
            .toList()

        // 3. Añadir escalonado: un marcador cada ~2 frames para no saturar el UI thread
        nuevosAañadir.forEachIndexed { index, info ->
            val runnable = Runnable {
                if (googleMap != null) {
                    googleMap?.addMarker(
                        MarkerOptions()
                            .position(info.posicion)
                            .icon(iconoRadar)
                            .title(info.titulo)
                            .anchor(0.5f, 0.5f)
                            .zIndex(10f)
                    )?.let { radaresCargados[info.id] = it }
                }
            }
            callbacksMarcadores.add(runnable)
            handlerMarcadores.postDelayed(runnable, index * MS_ENTRE_MARCADORES)
        }

        Log.d("MapManager",
            "Radares: ${nuevos.size} en radio | " +
                    "+${nuevosAañadir.size} añadidos (escalonados) | " +
                    "-${idsEliminar.size} eliminados"
        )
    }

    // ── Icono de radar generado por código (cacheado vía lazy) ──
    private fun crearIconoRadar(): BitmapDescriptor {
        val size   = 64
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx     = size / 2f
        val cy     = size / 2f

        Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.color = Color.parseColor("#CCFF3B30")
            it.style = Paint.Style.FILL
            canvas.drawCircle(cx, cy, cx - 2f, it)
        }

        Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.color       = Color.WHITE
            it.style       = Paint.Style.STROKE
            it.strokeWidth = 3f
            canvas.drawCircle(cx, cy, cx - 3f, it)
        }

        Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.color          = Color.WHITE
            it.textSize       = 28f
            it.textAlign      = Paint.Align.CENTER
            it.isFakeBoldText = true
            canvas.drawText("R", cx, cy + 10f, it)
        }

        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }

    // ── Cámara ──
    private fun moverCamara(posicion: LatLng) {
        val camara = CameraPosition.Builder()
            .target(posicion)
            .zoom(ZOOM_NORMAL)
            .bearing(ultimoBearing)
            .tilt(TILT)
            .build()
        // moveCamera en lugar de animateCamera: evita animaciones encadenadas
        // que saturan la GPU en hardware limitado como el ac8257
        googleMap?.moveCamera(CameraUpdateFactory.newCameraPosition(camara))
    }

    fun centrarEnMiUbicacion() {
        miUbicacion?.let { moverCamara(it) }
    }

    // ── Buscador ──
    fun buscar(consulta: String) {
        estaNavegando = true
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
            Log.e("MapManager", "Error abriendo Maps: $e")
        }
    }

    fun limpiarBusqueda() {
        estaNavegando = false
        marcadorDestino?.remove()
        marcadorDestino = null
        miUbicacion?.let { moverCamara(it) }
    }
}
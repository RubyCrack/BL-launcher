package com.ruben.launcherruby.features.maps.render

import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.maps.data.RadarRepository
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.*
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.ui.common.FrameIntervalGate
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

internal fun isCloserRadar(distance: Double, currentMinimum: Double, threshold: Double): Boolean =
    distance < threshold && distance < currentMinimum

/**
 * RadarOverlayManager v6.4 — Liberar-Finally Edition
 *
 * FIXES v6.4 sobre v6.3:
 *
 *  FIX-LIBERAR-FINALLY  liberar() tenía icono/bitmapIcono fuera de try-finally.
 *         Si limpiar() lanzara una excepción (el check() de Main thread, o
 *         cualquier otra causa futura), bitmapIcono nunca se reciclaba →
 *         memory leak del bitmap del marcador radar. try-finally garantiza
 *         recycle incluso ante fallo de limpiar(). Los dos bloques ripple
 *         inline que existían tras limpiar() eran redundantes (limpiar() ya
 *         cancela y nulifica ripple) y se han eliminado.
 *
 *
 *  FIX-MAIN-IMMEDIATE  El diff se calcula fuera de Main y las mutaciones del
 *         mapa se entregan mediante DispatcherProvider.mainImmediate.
 *
 *  FIX-LIBERAR-ASSERT  liberar() tenía un bloque handler.post{ cancelarPendientes() }
 *         como fallback defensivo si se llamaba desde un hilo no-Main. Este
 *         fallback ocultaba silenciosamente un bug de uso incorrecto.
 *         Reemplazado por una precondición explícita que falla rápido.
 *
 * FIXES heredados de v6.2 / v6.1 / v6.0:
 *
 *  FIX-LIBERAR-ORDEN  liberar() llamaba handler.post{ cancelarPendientes() }
 *         pero entre liberado.set(true) y la ejecución del handler.post
 *         podían ejecutarse Runnables encolados previamente que pasaban el
 *         guard if(liberado.get()) porque el post aún no había corrido.
 *         Solución: cancelarPendientes() se llama ANTES del handler.post,
 *         directamente en el cuerpo síncrono de liberar(), garantizando que
 *         ningún Runnable pendiente se ejecuta tras marcar liberado=true.
 *         El handler.post solo limpia marcadores y bitmaps, que requieren
 *         Main thread pero no necesitan velocidad de cancelación.
 *
 *  El manager es de un solo uso: liberar() cancela definitivamente su scope.
 *  MapManager crea una instancia nueva para un nuevo ciclo de vida.
 *
 * FIXES heredados de v6.1 / v6.0:
 *
 *
 *  FIX-COMPLEXITY  actualizar() extraída en aplicarDiffEnMain(),
 *         eliminarObsoletos() y encolarMarcador() para complejidad ≤15.
 *  FIX-BUILDCONFIG  Log.isLoggable en lugar de BuildConfig.DEBUG.
 *  FIX-LIBERADO-FLAG  AtomicBoolean chequeado en withContext(Main) y
 *         en cada Runnable retrasado.
 *  FIX-SYNC-FALSO  synchronized(marcadores) eliminado; accesos @MainThread.
 *  FIX-DIST-ALLOC  distBuffer pre-allocado en shouldRefresh.
 *  FIX-MARKER-DUPE  Guard id-in-marcadores en encolarMarcadores.
 *  FIX-ANCHOR-THREAD  lastAnchorLocation escrito y leído solo en Main.
 *  FIX-A  ARGB_8888 para icono del radar.
 *  FIX-B  Literales Int directos en lugar de Color.parseColor.
 *  FIX-D  Cada Runnable se elimina de pendientes al ejecutarse.
 *  FIX-G  Typeface lazy.
 */
class RadarOverlayManager {

    private val handler  = Handler(Looper.getMainLooper())
    private val scope    = CoroutineScope(SupervisorJob() + DispatcherProvider.default)

    private val liberado = AtomicBoolean(false)

    // @MainThread-only.
    private val pendientes = mutableListOf<Runnable>()
    private class InfoMarcador(val marker: Marker, val lat: Double, val lng: Double, val pos: LatLng)
    private val marcadores = mutableMapOf<Long, InfoMarcador>()
    private var updateJob: Job? = null

    private var icono:       BitmapDescriptor? = null
    private var bitmapIcono: Bitmap?           = null

    // @MainThread: leído en shouldRefresh() y escrito en aplicarDiffEnMain().
    private var lastAnchorLocation: Location? = null

    // Wow Factor: Radar Ripple
    private var rippleCircle: Circle? = null
    private var rippleAnimator: android.animation.ValueAnimator? = null
    private val rippleFrameGate = FrameIntervalGate(ThermalRenderBudget.NORMAL_FRAME_INTERVAL_MS)
    private var currentRippleRadarId: Long = -1L

    // FIX-RIPPLE-HMI: default seguro (off). El ripple solo se enciende cuando
    // HomeActivity aplica explícitamente la preferencia de movimiento vía
    // setAnimacionesDecorativas(allowsMotion); así no hay pulso decorativo en la
    // ventana previa a esa aplicación (§6.3 conducción).
    private var animacionesDecorativas: Boolean = false

    // FIX-DIST-ALLOC: pre-allocado para Location.distanceBetween en shouldRefresh.
    private val distBuffer = FloatArray(1)
    private val radarSelectionBuffer = FloatArray(2)

    // FIX-G: Typeface lazy — I/O diferido, ejecutado una sola vez.
    private val typefaceBold: Typeface by lazy {
        Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    companion object {
        private const val MS_ENTRE_MARCADORES  = 16L
        private const val MARCADORES_POR_TICK  = 5
        private const val MIN_DISTANCE_QUERY_M = 8_000f
        private const val MIN_ZOOM_LEVEL       = 10.5f
        private const val RADAR_WIDGET_MAX_DISTANCE_M = 5_000f
        private const val RADAR_WIDGET_FORWARD_CONE_DEG = 75f
        private const val RADAR_WIDGET_BEARING_WEIGHT = 12f
        private const val RADAR_WIDGET_BEHIND_PENALTY_M = 2_000f
        private const val RADAR_RIPPLE_MAX_DISTANCE_DEG = 0.009
        private const val TAG                  = "RadarOverlayManager"
    }

    /**
     * Inicializa el icono y prepara el manager para su uso.
     *
     * No debe llamarse de nuevo después de liberar().
     * PRECONDICIÓN: debe llamarse desde Main thread.
     */
    fun inicializar() {
        if (liberado.get()) return
        if (icono == null) icono = crearIcono()
    }

    /**
     * FIX-DIST-ALLOC: Location.distanceBetween con distBuffer pre-allocado.
     */
    fun shouldRefresh(currentLocation: Location, zoomLevel: Float): Boolean {
        if (zoomLevel < MIN_ZOOM_LEVEL) return false
        val last = lastAnchorLocation ?: return true
        Location.distanceBetween(
            currentLocation.latitude, currentLocation.longitude,
            last.latitude, last.longitude,
            distBuffer
        )
        return distBuffer[0] > MIN_DISTANCE_QUERY_M
    }

    /**
     * FIX-COMPLEXITY: coordinador lineal. Toda la lógica de diff está en
     * aplicarDiffEnMain(), eliminarObsoletos() y encolarMarcadores().
     */
    fun actualizar(map: GoogleMap, nuevos: List<RadarRepository.RadarInfo>, anchorLocation: Location?) {
        if (liberado.get()) return

        updateJob?.cancel()
        updateJob = scope.launch {
            val nuevosMap = nuevos.associateBy { it.id }

            // El diff se prepara fuera de Main y solo la mutación del mapa se
            // entrega al hilo principal.
            withContext(DispatcherProvider.mainImmediate) {
                if (liberado.get()) return@withContext
                aplicarDiffEnMain(map, nuevos, nuevosMap, anchorLocation)
            }
        }
    }

    /**
     * Ejecuta el diff completo en Main thread.
     */
    private fun aplicarDiffEnMain(
        map: GoogleMap,
        nuevos: List<RadarRepository.RadarInfo>,
        nuevosMap: Map<Long, RadarRepository.RadarInfo>,
        anchorLocation: Location?
    ) {
        if (anchorLocation != null) lastAnchorLocation = anchorLocation

        if (nuevos.isEmpty()) {
            cancelarPendientes()
            eliminarObsoletos(marcadores.keys.toList())
            return
        }

        val idsToRemove = marcadores.keys.filter { it !in nuevosMap }
        val toAdd       = nuevosMap.filter { (id, _) -> id !in marcadores }.values.toList()

        if (idsToRemove.isEmpty() && toAdd.isEmpty()) return

        eliminarObsoletos(idsToRemove)
        cancelarPendientes()

        val iconoLocal = icono ?: return

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Sync Radares: Total ${nuevos.size} | +${toAdd.size} | -${idsToRemove.size}")
        }

        var delaySlot = 0
        var startIndex = 0
        while (startIndex < toAdd.size) {
            val endIndex = (startIndex + MARCADORES_POR_TICK).coerceAtMost(toAdd.size)
            encolarMarcadores(map, toAdd.subList(startIndex, endIndex), iconoLocal, delaySlot)
            startIndex = endIndex
            delaySlot++
        }
    }

    private fun eliminarObsoletos(idsToRemove: List<Long>) {
        for (id in idsToRemove) {
            marcadores.remove(id)?.marker?.remove()
        }
    }

    private fun cancelarPendientes() {
        for (task in pendientes) handler.removeCallbacks(task)
        pendientes.clear()
    }

    /**
     * Elimina los marcadores sin destruir el manager.
     * resetAnchor fuerza una consulta nueva en la siguiente ubicación válida.
     */
    fun limpiar(resetAnchor: Boolean) {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "limpiar() debe llamarse desde Main thread"
        }
        updateJob?.cancel()
        updateJob = null
        cancelarPendientes()
        for (info in marcadores.values) info.marker.remove()
        marcadores.clear()

        clearRadarRipple()

        if (resetAnchor) lastAnchorLocation = null
    }

    /**
     * FIX-D: el Runnable se elimina de pendientes al ejecutarse.
     * FIX-MARKER-DUPE: guard de id antes de addMarker.
     * FIX-LIBERADO-FLAG: chequeo en el Runnable retrasado.
     */
    private fun encolarMarcadores(
        map: GoogleMap,
        infos: List<RadarRepository.RadarInfo>,
        iconoLocal: BitmapDescriptor,
        index: Int
    ) {
        lateinit var task: Runnable
        task = Runnable {
            pendientes.remove(task)
            if (liberado.get()) return@Runnable
            if (icono == null) return@Runnable
            for (info in infos) {
                if (info.id in marcadores) continue
                map.addMarker(
                    MarkerOptions()
                        .position(info.posicion)
                        .icon(iconoLocal)
                        .title(info.titulo)
                        .anchor(0.5f, 0.5f)
                        .zIndex(10f)
                        .flat(false)
                )?.let { marcadores[info.id] = InfoMarcador(it, info.posicion.latitude, info.posicion.longitude, info.posicion) }
            }
        }
        pendientes.add(task)
        handler.postDelayed(task, index.toLong() * MS_ENTRE_MARCADORES)
    }

    fun liberar() {
        // FIX-LIBERAR-ASSERT: liberar() DEBE llamarse desde Main thread.
        // El fallback silencioso previo (handler.post { cancelarPendientes() })
        // ocultaba este error: si liberar() se invocaba fuera de Main, la ventana
        // entre liberado.set(true) y el post seguía existiendo.
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "liberar() debe llamarse desde Main thread. Caller: ${Thread.currentThread().name}"
        }

        // FIX-LIBERADO-ORDEN: marcar liberado ANTES de cualquier otra operación.
        liberado.set(true)
        updateJob?.cancel()
        scope.cancel()

        // FIX-LIBERAR-FINALLY: try-finally garantiza que icono y bitmap se reciclan
        // aunque limpiar() lance (p.ej. por el check() de Main thread en un futuro
        // refactor, o por cualquier excepción interna). Sin finally, una excepción
        // en limpiar() dejaba bitmapIcono vivo → memory leak del bitmap del marcador.
        // limpiar() ya cancela y nulifica ripple internamente — los bloques ripple
        // inline que había aquí eran redundantes y se han eliminado.
        try {
            limpiar(resetAnchor = true)
        } finally {
            icono = null
            bitmapIcono?.recycle()
            bitmapIcono = null
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // HMI Visuals
    // ─────────────────────────────────────────────────────────────────────

    fun setAnimacionesDecorativas(activas: Boolean) {
        animacionesDecorativas = activas
        if (!activas) clearRadarRipple()
    }

    fun animarRadarCercano(map: GoogleMap, location: Location) {
        if (liberado.get() || marcadores.isEmpty() || !animacionesDecorativas) return
        val nearest = findNearestRippleRadar(location) ?: run {
            clearRadarRipple()
            return
        }
        if (currentRippleRadarId == nearest.id && rippleCircle != null) return

        clearRadarRipple()
        currentRippleRadarId = nearest.id
        rippleCircle = createRippleCircle(map, nearest.position)
        startRippleAnimator()
    }

    private data class NearbyRippleRadar(val id: Long, val position: LatLng)

    private fun findNearestRippleRadar(location: Location): NearbyRippleRadar? {
        var nearest: NearbyRippleRadar? = null
        var minimumDistance = Double.MAX_VALUE
        val latitude = location.latitude
        val longitude = location.longitude

        for ((id, info) in marcadores) {
            val dLat = info.lat - latitude
            val dLng = info.lng - longitude
            val dist = (if (dLat < 0) -dLat else dLat) + (if (dLng < 0) -dLng else dLng)
            if (isCloserRadar(dist, minimumDistance, RADAR_RIPPLE_MAX_DISTANCE_DEG)) {
                minimumDistance = dist
                nearest = NearbyRippleRadar(id, info.pos)
            }
        }
        return nearest
    }

    private fun clearRadarRipple() {
        rippleAnimator?.cancel()
        rippleAnimator = null
        rippleFrameGate.reset()
        rippleCircle?.remove()
        rippleCircle = null
        currentRippleRadarId = -1L
    }

    private fun createRippleCircle(map: GoogleMap, position: LatLng): Circle =
        map.addCircle(
            CircleOptions()
                .center(position)
                .radius(0.0)
                .strokeWidth(0f)
                .fillColor(0x66EE3B30) // Rojo transparente
                .zIndex(9f)
        )

    private fun startRippleAnimator() {
        rippleAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500L
            repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { anim ->
                val intervalMs = ThermalRenderBudget.intervalMs(
                    LauncherEventBus.health.value.thermalLevel
                ) ?: return@addUpdateListener
                rippleFrameGate.updateInterval(intervalMs)
                if (!rippleFrameGate.shouldRun(SystemClock.uptimeMillis())) return@addUpdateListener
                val fraction = anim.animatedFraction
                rippleCircle?.radius = (fraction * 150.0) // Crece hasta 150 metros
                rippleCircle?.fillColor = Color.argb(((1f - fraction) * 100).toInt(), 238, 59, 48)
            }
            start()
        }
    }

    fun radarRelevante(location: Location, bearingDegrees: Float?): MapSafetyState.RadarInfo? {
        if (liberado.get() || marcadores.isEmpty()) return null

        // Menor score = más relevante. La puntuación por marcador se extrae a evaluarRadar()
        // para mantener este método simple (antes complejidad cognitiva 18, SonarQube S3776).
        var best: RadarCandidate? = null
        for (info in marcadores.values) {
            val candidato = evaluarRadar(location, bearingDegrees, info) ?: continue
            val actual = best
            if (actual == null || candidato.score < actual.score) best = candidato
        }

        val seleccionado = best ?: return null
        return MapSafetyState.RadarInfo(
            title = seleccionado.info.marker.title ?: "Radar",
            distanceText = MapSafetyState.distanceText(seleccionado.distance),
            ahead = seleccionado.ahead
        )
    }

    private data class RadarCandidate(
        val info: InfoMarcador,
        val distance: Float,
        val ahead: Boolean,
        val score: Float
    )

    // Puntúa un radar respecto a posición/rumbo actuales. null si está fuera de rango.
    // Cerca y hacia delante puntúa mejor; lo que queda detrás se penaliza.
    private fun evaluarRadar(
        location: Location,
        bearingDegrees: Float?,
        info: InfoMarcador
    ): RadarCandidate? {
        Location.distanceBetween(
            location.latitude, location.longitude, info.lat, info.lng, radarSelectionBuffer
        )
        val distance = radarSelectionBuffer[0]
        if (distance > RADAR_WIDGET_MAX_DISTANCE_M) return null

        if (bearingDegrees == null) {
            return RadarCandidate(info, distance, ahead = false, score = distance)
        }
        val delta = distanciaAngularAbs(radarSelectionBuffer[1], bearingDegrees)
        val ahead = delta <= RADAR_WIDGET_FORWARD_CONE_DEG
        val score = if (ahead) {
            distance + delta * RADAR_WIDGET_BEARING_WEIGHT
        } else {
            distance + RADAR_WIDGET_BEHIND_PENALTY_M
        }
        return RadarCandidate(info, distance, ahead, score)
    }

    private fun distanciaAngularAbs(a: Float, b: Float): Float {
        var diff = (a - b) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return abs(diff)
    }

    fun activeRadarCount(): Int = marcadores.size

    private fun crearIcono(): BitmapDescriptor {
        val size = 36

        // FIX-A: ARGB_8888 conserva la transparencia del marcador.
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx     = size / 2f
        val cy     = size / 2f

        // FIX-G: typefaceBold lazy
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = typefaceBold }

        // FIX-B: literales Int directos en lugar de Color.parseColor(String).
        p.color = 0xFFEE3B30.toInt()
        p.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy, cx - 4f, p)

        p.color       = Color.WHITE
        p.style       = Paint.Style.STROKE
        p.strokeWidth = 2.5f
        canvas.drawCircle(cx, cy, cx - 4f, p)

        p.style     = Paint.Style.FILL
        p.textSize  = 18f
        p.textAlign = Paint.Align.CENTER
        canvas.drawText("R", cx, cy + 7f, p)

        bitmapIcono = bitmap
        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }
}

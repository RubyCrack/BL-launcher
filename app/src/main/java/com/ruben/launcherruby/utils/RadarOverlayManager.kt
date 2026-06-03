package com.ruben.launcherruby.utils

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.*
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean

/**
 * RadarOverlayManager v6.1 — AC8257 Hardened Edition
 *
 * FIXES v6.1 sobre v6.0:
 *
 *  FIX-COMPLEXITY  actualizar() tenía complejidad cognitiva 35 (SonarQube S3776,
 *         límite 15). Causa: coroutine + withContext + dos bucles + lateinit var
 *         task + lambdas anidadas, concentrado en una única función.
 *         Solución: extraídas tres funciones privadas —
 *           · aplicarDiffEnMain()  coordinador del diff en Main thread
 *           · eliminarObsoletos()  cleanup de marcadores caducados
 *           · encolarMarcador()    staggered add de un único marcador
 *         actualizar() queda como coordinador lineal de ~10 líneas.
 *         Sin cambio de comportamiento ni de rendimiento.
 *
 *  FIX-BUILDCONFIG  BuildConfig.DEBUG causaba "Unresolved reference".
 *         Reemplazado por Log.isLoggable(TAG, Log.DEBUG): sin imports extra,
 *         mismo short-circuit en producción, activable en campo sin recompilar.
 *
 * FIXES heredados de v6.0 / v5.1 / v5.0:
 *
 *  FIX-LIBERADO-FLAG  AtomicBoolean chequeado en withContext(Main) y en
 *         cada Runnable retrasado para evitar accesos post-liberar().
 *
 *  FIX-SYNC-FALSO  synchronized(marcadores) eliminado. Todos los accesos
 *         a marcadores son @MainThread-only. El diff se calcula en Main.
 *
 *  FIX-DIST-ALLOC  shouldRefresh usa distBuffer pre-allocado en lugar de
 *         distanceTo() que creaba FloatArray(1) por llamada.
 *
 *  FIX-MARKER-DUPE  Guard id-in-marcadores en encolarMarcador().
 *
 *  FIX-ANCHOR-THREAD  lastAnchorLocation escrito y leído solo en Main.
 *  FIX-A              ARGB_8888 para icono del radar: conserva alpha y evita
 *                     fondo negro en Google Maps.
 *  FIX-B              Literales Int directos en lugar de Color.parseColor.
 *  FIX-D              Cada Runnable se elimina de pendientes al ejecutarse.
 *  FIX-G              Typeface lazy.
 */
class RadarOverlayManager {

    private val handler  = Handler(Looper.getMainLooper())
    private val scope    = CoroutineScope(SupervisorJob() + DispatcherProvider.default)

    // FIX-LIBERADO-FLAG
    private val liberado = AtomicBoolean(false)

    // @MainThread-only: cada acceso ocurre en Main thread.
    private val pendientes = mutableListOf<Runnable>()
    private val marcadores = mutableMapOf<Long, Marker>()
    private var updateJob: Job? = null

    private var icono:       BitmapDescriptor? = null
    private var bitmapIcono: Bitmap?           = null

    // @MainThread: leído en shouldRefresh() y escrito en aplicarDiffEnMain().
    private var lastAnchorLocation: Location? = null

    // FIX-DIST-ALLOC: pre-allocado para Location.distanceBetween en shouldRefresh.
    private val distBuffer = FloatArray(1)

    // FIX-G: Typeface lazy — I/O diferido, ejecutado una sola vez.
    private val typefaceBold: Typeface by lazy {
        Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    companion object {
        private const val MS_ENTRE_MARCADORES  = 16L
        private const val MARCADORES_POR_TICK  = 5
        private const val MIN_DISTANCE_QUERY_M = 8_000f
        private const val MIN_ZOOM_LEVEL       = 13.5f
        private const val TAG                  = "RadarOverlayManager"
    }

    fun inicializar() {
        if (icono == null) icono = crearIcono()
    }

    /**
     * FIX-DIST-ALLOC: Location.distanceBetween con distBuffer pre-allocado
     * en lugar de distanceTo() que alloca FloatArray(1) por llamada.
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
     * aplicarDiffEnMain(), eliminarObsoletos() y encolarMarcador().
     */
    fun actualizar(map: GoogleMap, nuevos: List<RadarRepository.RadarInfo>, anchorLocation: Location?) {
        if (liberado.get()) return

        updateJob?.cancel()
        updateJob = scope.launch {
            // Único trabajo en Default: construir el índice sobre la lista
            // inmutable recibida como parámetro — sin tocar marcadores.
            val nuevosMap = nuevos.associateBy { it.id }

            withContext(DispatcherProvider.main) {
                // FIX-LIBERADO-FLAG: chequear tras el salto de contexto.
                if (liberado.get()) return@withContext
                aplicarDiffEnMain(map, nuevos, nuevosMap, anchorLocation)
            }
        }
    }

    /**
     * Ejecuta el diff completo en Main thread.
     * FIX-COMPLEXITY: extraído de actualizar() para reducir complejidad cognitiva.
     * Todos los accesos a marcadores son @MainThread-only.
     */
    private fun aplicarDiffEnMain(
        map: GoogleMap,
        nuevos: List<RadarRepository.RadarInfo>,
        nuevosMap: Map<Long, RadarRepository.RadarInfo>,
        anchorLocation: Location?
    ) {
        // FIX-ANCHOR-THREAD: escritura en Main, igual que la lectura.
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

        // FIX-BUILDCONFIG: Log.isLoggable hace short-circuit sin BuildConfig.
        // Activar en campo: adb shell setprop log.tag.RadarOverlayManager D
        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(TAG, "Sync Radares: Total ${nuevos.size} | +${toAdd.size} | -${idsToRemove.size}")
        }

        var batchIndex = 0
        var startIndex = 0
        while (startIndex < toAdd.size) {
            val endIndex = (startIndex + MARCADORES_POR_TICK).coerceAtMost(toAdd.size)
            encolarMarcadores(map, toAdd.subList(startIndex, endIndex), iconoLocal, batchIndex)
            startIndex = endIndex
            batchIndex++
        }
    }

    /**
     * Elimina del mapa y del índice los marcadores caducados.
     * FIX-COMPLEXITY: extraído para reducir complejidad cognitiva.
     */
    private fun eliminarObsoletos(idsToRemove: List<Long>) {
        for (id in idsToRemove) {
            marcadores.remove(id)?.remove()
        }
    }

    private fun cancelarPendientes() {
        for (task in pendientes) handler.removeCallbacks(task)
        pendientes.clear()
    }

    /**
     * Encola un lote pequeño de marcadores con retardo de frame (Anti-Jank).
     * FIX-COMPLEXITY: extraído para reducir complejidad cognitiva.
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
                // FIX-MARKER-DUPE: no duplicar si ya fue añadido por una llamada posterior.
                if (info.id in marcadores) continue
                map.addMarker(
                    MarkerOptions()
                        .position(info.posicion)
                        .icon(iconoLocal)
                        .title(info.titulo)
                        .anchor(0.5f, 0.5f)
                        .zIndex(10f)
                        .flat(false)
                )?.let { marcadores[info.id] = it }
            }
        }
        pendientes.add(task)
        handler.postDelayed(task, index.toLong() * MS_ENTRE_MARCADORES)
    }

    fun liberar() {
        // FIX-LIBERADO-FLAG: marcar antes de cancelar el scope y antes del
        // handler.post, para que cualquier withContext(Main) en vuelo lo vea.
        liberado.set(true)
        updateJob?.cancel()
        scope.cancel()

        handler.post {
            cancelarPendientes()
            for (marker in marcadores.values) marker.remove()
            marcadores.clear()
            icono = null
            bitmapIcono?.recycle()
            bitmapIcono = null
            lastAnchorLocation = null
        }
    }

    // ─────────────────────────────────────────────────────────────────────
    // HMI Visuals
    // ─────────────────────────────────────────────────────────────────────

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

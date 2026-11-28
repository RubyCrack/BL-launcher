package com.ruben.launcherruby.features.maps.render

import android.content.Context
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkEvent
import com.ruben.launcherruby.core.diagnostics.recording.MapWorkHandle
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.*
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalRenderBudget
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.features.maps.BestEffortCleanupRunner
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.ui.common.FrameIntervalGate
import kotlinx.coroutines.*
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

internal fun isCloserRadar(distance: Double, currentMinimum: Double, threshold: Double): Boolean =
    distance < threshold && distance < currentMinimum

internal fun clearRadarRippleIfRemoved(
    currentRippleRadarId: Long,
    removedRadarIds: Collection<Long>,
    clearRipple: () -> Unit
) {
    if (currentRippleRadarId >= 0L && currentRippleRadarId in removedRadarIds) {
        clearRipple()
    }
}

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
 *  FIX-MAIN-IMMEDIATE  El diff compara estado @MainThread y las mutaciones del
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
 *  FIX-MARKER-DUPE  Guard id-in-marcadores en encolarMarcadores.
 *  FIX-A  Icono ilustrado transparente reducido fuera del hilo principal.
 *  FIX-D  Cada Runnable se elimina de pendientes al ejecutarse.
 */
class RadarOverlayManager(private val context: Context) {

    private var workDiagnostics: MapWorkHandle? = null

    internal fun setWorkDiagnostics(work: MapWorkHandle) {
        workDiagnostics = work
    }

    private val handler  = Handler(Looper.getMainLooper())
    private val scope    = CoroutineScope(SupervisorJob() + DispatcherProvider.computation)

    private val liberado = AtomicBoolean(false)

    // @MainThread-only.
    private val pendientes = mutableListOf<Runnable>()
    private class InfoMarcador(
        val marker: Marker,
        var record: RadarRecord,
        var pos: LatLng
    )
    private val marcadores = mutableMapOf<Long, InfoMarcador>()
    private var updateJob: Job? = null
    private var iconLoading = false
    private var attachedMap: WeakReference<GoogleMap>? = null
    private var latestRecords: List<RadarRecord> = emptyList()

    private var icono:       BitmapDescriptor? = null
    private var bitmapIcono: Bitmap?           = null

    // Wow Factor: Radar Ripple
    private var rippleCircle: Circle? = null
    private var rippleAnimator: android.animation.ValueAnimator? = null
    private val rippleFrameGate = FrameIntervalGate(RIPPLE_FRAME_INTERVAL_MIN_MS)
    // Keep the selection after the pulse ends so a later GPS fix cannot restart it.
    private var currentRippleRadarId: Long = -1L

    // FIX-RIPPLE-HMI: default seguro (off). El ripple solo se enciende cuando
    // HomeActivity aplica explícitamente la preferencia de movimiento vía
    // setAnimacionesDecorativas(allowsMotion); así no hay pulso decorativo en la
    // ventana previa a esa aplicación (§6.3 conducción).
    private var animacionesDecorativas: Boolean = false

    companion object {
        private const val MS_ENTRE_MARCADORES  = 16L
        private const val MARCADORES_POR_TICK  = 5
        private const val RADAR_RIPPLE_MAX_DISTANCE_DEG = 0.009
        private const val RIPPLE_FRAME_INTERVAL_MIN_MS = 100L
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
        if (icono == null) loadRadarIcon()
    }

    /**
     * FIX-COMPLEXITY: coordinador lineal. Toda la lógica de diff está en
     * aplicarDiffEnMain(), eliminarObsoletos() y encolarMarcadores().
     */
    fun actualizar(map: GoogleMap, nuevos: List<RadarRecord>) {
        if (liberado.get()) return

        updateJob?.cancel()
        updateJob = null
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyUpdateOnMain(map, nuevos)
            return
        }
        updateJob = scope.launch(DispatcherProvider.mainImmediate) {
            if (liberado.get()) return@launch
            applyUpdateOnMain(map, nuevos)
        }
    }

    private fun applyUpdateOnMain(map: GoogleMap, nuevos: List<RadarRecord>) {
        attachedMap = WeakReference(map)
        latestRecords = nuevos.toList()
        if (icono == null) {
            loadRadarIcon()
            return
        }
        aplicarDiffEnMain(map, latestRecords)
    }

    /**
     * Ejecuta el diff completo en Main thread.
     */
    private fun aplicarDiffEnMain(
        map: GoogleMap,
        nuevos: List<RadarRecord>
    ) {
        val diff = RadarOverlayDeliveryPolicy.resolve(
            cancelPending = ::cancelarPendientes,
            currentRecords = { marcadores },
            incoming = nuevos,
            recordOf = { it.record }
        )
        if (diff.isEmpty) return

        eliminarObsoletos(diff.idsToRemove)
        actualizarPersistentes(diff.recordsToUpdate)

        if (Log.isLoggable(TAG, Log.DEBUG)) {
            Log.d(
                TAG,
                "Sync Radares: Total ${nuevos.size} | +${diff.recordsToAdd.size} " +
                    "| ~${diff.recordsToUpdate.size} | -${diff.idsToRemove.size}"
            )
        }

        if (diff.recordsToAdd.isEmpty()) return
        val iconoLocal = icono ?: return
        var delaySlot = 0
        var startIndex = 0
        while (startIndex < diff.recordsToAdd.size) {
            val endIndex = (startIndex + MARCADORES_POR_TICK).coerceAtMost(diff.recordsToAdd.size)
            encolarMarcadores(
                map,
                diff.recordsToAdd.subList(startIndex, endIndex),
                iconoLocal,
                delaySlot
            )
            startIndex = endIndex
            delaySlot++
        }
    }

    private fun actualizarPersistentes(updates: List<RadarOverlayRecordUpdate>) {
        for (update in updates) {
            val record = update.record
            val markerInfo = marcadores[record.id] ?: continue
            var updated = true
            if (update.positionChanged) {
                val position = LatLng(record.latitude, record.longitude)
                if (runGms("marker.position") { markerInfo.marker.position = position } != null) {
                    markerInfo.pos = position
                    if (currentRippleRadarId == record.id) {
                        rippleCircle?.let { circle -> runGms("circle.center") { circle.center = position } }
                    }
                } else {
                    updated = false
                }
            }
            if (update.titleChanged) {
                if (runGms("marker.title") { markerInfo.marker.title = record.title } == null) {
                    updated = false
                }
            }
            if (updated) markerInfo.record = record
        }
    }

    private fun eliminarObsoletos(idsToRemove: List<Long>) {
        clearRadarRippleIfRemoved(currentRippleRadarId, idsToRemove, ::clearRadarRipple)
        for (id in idsToRemove) {
            marcadores.remove(id)?.let { info ->
                runGms("marker.remove") { info.marker.remove() }
            }
        }
    }

    private fun cancelarPendientes() {
        for (task in pendientes) handler.removeCallbacks(task)
        pendientes.clear()
    }

    fun pausePublications() {
        updateJob?.cancel()
        updateJob = null
        cancelarPendientes()
        attachedMap = null
        latestRecords = emptyList()
    }

    @JvmOverloads
    fun onLowMemory(clearMarkers: Boolean = false) {
        if (liberado.get()) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { onLowMemory(clearMarkers) }
            return
        }
        runCatching { clearRadarRipple() }.onFailure { recordGmsError("clearRipple", it) }
        if (clearMarkers) {
            pausePublications()
            val markersToRemove = marcadores.values.toList()
            marcadores.clear()
            markersToRemove.forEach { info ->
                runGms("marker.remove") { info.marker.remove() }
            }
        }
    }

    /** Elimina marcadores, callbacks y animaciones sin destruir el manager. */
    fun limpiar() {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "limpiar() debe llamarse desde Main thread"
        }
        updateJob?.cancel()
        updateJob = null
        attachedMap = null
        latestRecords = emptyList()
        val markersToRemove = marcadores.values.toList()
        marcadores.clear()
        val steps: List<() -> Unit> = listOf(::cancelarPendientes, ::clearRadarRipple) +
            markersToRemove.map { info -> { info.marker.remove() } }
        BestEffortCleanupRunner.run(*steps.toTypedArray())?.let { throw it }
    }
    /**
     * FIX-D: el Runnable se elimina de pendientes al ejecutarse.
     * FIX-MARKER-DUPE: guard de id antes de addMarker.
     * FIX-LIBERADO-FLAG: chequeo en el Runnable retrasado.
     */
    private fun encolarMarcadores(
        map: GoogleMap,
        infos: List<RadarRecord>,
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
                val position = LatLng(info.latitude, info.longitude)
                runGms("addMarker") {
                    map.addMarker(
                        MarkerOptions()
                            .position(position)
                            .icon(iconoLocal)
                            .title(info.title)
                            .anchor(0.5f, 0.5f)
                            .zIndex(10f)
                            .flat(false)
                    )
                }?.let { marker ->
                    marcadores[info.id] = InfoMarcador(marker, info, position)
                }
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
            limpiar()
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
        if (!activas) stopRadarRipple()
    }

    fun animarRadarCercano(map: GoogleMap, location: Location) {
        if (liberado.get() || marcadores.isEmpty() || !animacionesDecorativas) return
        var nearestId = -1L
        var nearestPos: LatLng? = null
        var minimumDistance = Double.MAX_VALUE
        val latitude = location.latitude
        val longitude = location.longitude

        for ((id, info) in marcadores) {
            val dLat = info.record.latitude - latitude
            val dLng = info.record.longitude - longitude
            val dist = (if (dLat < 0) -dLat else dLat) + (if (dLng < 0) -dLng else dLng)
            if (isCloserRadar(dist, minimumDistance, RADAR_RIPPLE_MAX_DISTANCE_DEG)) {
                minimumDistance = dist
                nearestId = id
                nearestPos = info.pos
            }
        }
        val position = nearestPos ?: run {
            clearRadarRipple()
            return
        }
        if (currentRippleRadarId == nearestId) return

        clearRadarRipple()
        val circle = createRippleCircle(map, position) ?: return
        currentRippleRadarId = nearestId
        rippleCircle = circle
        startRippleAnimator()
    }

    private fun clearRadarRipple() {
        currentRippleRadarId = -1L
        stopRadarRipple()
    }

    private fun stopRadarRipple() {
        val animator = rippleAnimator
        val circle = rippleCircle
        if (animator == null && circle == null) return
        rippleAnimator = null
        rippleCircle = null
        BestEffortCleanupRunner.run(
            { workDiagnostics?.update(rippleActive = false) },
            {
                animator?.removeAllUpdateListeners()
                animator?.removeAllListeners()
                animator?.cancel()
            },
            { rippleFrameGate.reset() },
            { circle?.remove() }
        )?.let { throw it }
    }

    private fun createRippleCircle(map: GoogleMap, position: LatLng): Circle? =
        runGms("addCircle") {
            map.addCircle(
                CircleOptions()
                    .center(position)
                    .radius(0.0)
                    .strokeWidth(0f)
                    .fillColor(0x66EE3B30) // Rojo transparente
                    .zIndex(9f)
            )
        }

    private fun startRippleAnimator() {
        workDiagnostics?.update(rippleActive = true)
        rippleAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500L
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    stopRadarRipple()
                }
            })
            addUpdateListener { anim ->
                val budgetMs = ThermalRenderBudget.intervalMs(
                    LauncherEventBus.health.value.thermalLevel
                ) ?: return@addUpdateListener
                val intervalMs = budgetMs.coerceAtLeast(RIPPLE_FRAME_INTERVAL_MIN_MS)
                rippleFrameGate.updateInterval(intervalMs)
                if (!rippleFrameGate.shouldRun(SystemClock.uptimeMillis())) return@addUpdateListener
                val fraction = anim.animatedFraction
                rippleCircle?.let { circle ->
                    val updated = runGms("circle.update") {
                        circle.radius = (fraction * 150.0) // Crece hasta 150 metros
                        circle.fillColor = Color.argb(((1f - fraction) * 100).toInt(), 238, 59, 48)
                    } != null
                    if (updated) {
                        workDiagnostics?.record(MapWorkEvent.RIPPLE_FRAME)
                    } else {
                        runCatching { clearRadarRipple() }.onFailure { recordGmsError("clearRipple", it) }
                    }
                }
            }
        }
        rippleAnimator?.start()
    }

    private fun loadRadarIcon() {
        if (liberado.get() || icono != null || iconLoading) return
        iconLoading = true
        scope.launch {
            withContext(NonCancellable) {
                val decoded = withContext(DispatcherProvider.artwork) { decodeRadarIcon() }
                withContext(DispatcherProvider.mainImmediate) {
                    iconLoading = false
                    if (liberado.get()) {
                        decoded?.recycle()
                        return@withContext
                    }
                    val descriptor = decoded?.let {
                        runCatching { BitmapDescriptorFactory.fromBitmap(it) }
                            .onFailure { error -> recordGmsError("fromBitmap", error) }
                            .getOrNull()
                    }
                    if (descriptor != null) {
                        bitmapIcono = requireNotNull(decoded)
                        icono = descriptor
                    } else {
                        decoded?.recycle()
                        // Keep radar markers available if the custom resource cannot be decoded.
                        icono = runCatching {
                            BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
                        }.onFailure { recordGmsError("defaultMarker", it) }.getOrNull()
                    }
                    attachedMap?.get()?.let { map -> aplicarDiffEnMain(map, latestRecords) }
                }
            }
        }
    }

    private inline fun <T> runGms(operation: String, block: () -> T): T? =
        try {
            block()
        } catch (error: RuntimeException) {
            recordGmsError(operation, error)
            null
        }

    private fun recordGmsError(operation: String, error: Throwable) {
        val detail = "RadarOverlayManager $operation: ${error.javaClass.simpleName}"
        runCatching { MapDiagnostics.markError(detail) }
        runCatching { Log.w(TAG, detail, error) }
    }

    private fun decodeRadarIcon(): Bitmap? = runCatching {
        val resources = context.resources
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(resources, R.drawable.radar_marker, bounds)
        val targetPx = (48f * resources.displayMetrics.density).roundToInt().coerceAtLeast(48)
        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= targetPx &&
            bounds.outHeight / (sampleSize * 2) >= targetPx
        ) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inScaled = false
        }
        val sampled = BitmapFactory.decodeResource(resources, R.drawable.radar_marker, options)
            ?: return@runCatching null
        val scaled = try {
            Bitmap.createScaledBitmap(sampled, targetPx, targetPx, true)
        } catch (error: Throwable) {
            sampled.recycle()
            throw error
        }
        if (scaled !== sampled) sampled.recycle()
        scaled
    }.getOrNull()

}

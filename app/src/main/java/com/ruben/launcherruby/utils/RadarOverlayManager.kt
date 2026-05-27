package com.ruben.launcherruby.utils

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.Marker
import com.google.android.gms.maps.model.MarkerOptions
import kotlinx.coroutines.*

/**
 * Responsabilidad única: mantener sincronizados los marcadores de radar
 * en el mapa usando diff incremental y añadido escalonado.
 * 
 * MEJORAS v3.4.2:
 * 1. Background Diffing: el cálculo de radares nuevos/antiguos se realiza
 *    en un hilo de fondo (DispatcherProvider.default).
 */
class RadarOverlayManager {

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + DispatcherProvider.default)

    // Acceso confinado al UI thread (handler.post / postDelayed). Sin necesidad
    // de synchronizedList porque nunca hay mutación cruzada entre hilos.
    private val pendientes = mutableListOf<Runnable>()
    private val marcadores = mutableMapOf<Long, Marker>()

    // Icono creado en inicializar() — siempre en el UI thread
    private var icono: BitmapDescriptor? = null

    // FIX GE8300: mantener el Bitmap vivo hasta liberar().
    // BitmapDescriptorFactory.fromBitmap() puede diferir la copia a textura GL;
    // reciclar el Bitmap antes del primer render produce el icono negro o
    // corrupción de textura intermitente en la GE8300.
    private var bitmapIcono: Bitmap? = null

    companion object {
        // 150 ms entre marcadores: addMarker() ejecuta en el UI thread y es O(log n)
        // en Maps GL. Con 50 ms y 10+ radares los posts se solapan con el throttle
        // de cámara produciendo jank. A 150 ms la aparición es suave.
        private const val MS_ENTRE_MARCADORES = 150L
        private const val TAG                 = "RadarOverlayManager"
    }

    /** Llamar desde onMapReady (UI thread garantizado). */
    fun inicializar() {
        icono = crearIcono()
    }

    /** Aplica el resultado de una consulta al mapa. Seguro llamar desde cualquier hilo. */
    fun actualizar(map: GoogleMap, nuevos: List<RadarRepository.RadarInfo>) {
        scope.launch {
            val nuevosMap = nuevos.associateBy { it.id }

            // 1. Calcular diferencias en el hilo de fondo
            val idsToRemove = synchronized(marcadores) { marcadores.keys.filter { it !in nuevosMap } }
            val toAdd = synchronized(marcadores) {
                nuevosMap.filter { (id, _) -> id !in marcadores }.values.toList()
            }

            if (idsToRemove.isEmpty() && toAdd.isEmpty()) return@launch

            withContext(DispatcherProvider.main) {
                // 2. Eliminar los que ya no están (UI thread)
                idsToRemove.forEach { id ->
                    val m = synchronized(marcadores) { marcadores.remove(id) }
                    m?.remove()
                }

                val iconoLocal = icono ?: return@withContext

                // 3. Añadir escalonado para no saturar el UI thread
                toAdd.forEachIndexed { index, info ->
                    val addMarkerTask = Runnable {
                        if (icono == null) return@Runnable

                        map.addMarker(
                            MarkerOptions()
                                .position(info.posicion)
                                .icon(iconoLocal)
                                .title(info.titulo)
                                .anchor(0.5f, 0.5f)
                                .zIndex(10f)
                                .flat(false) // FIX HW: No planos para optimizar depth-test
                        )?.let { synchronized(marcadores) { marcadores[info.id] = it } }
                    }
                    pendientes.add(addMarkerTask)
                    handler.postDelayed(addMarkerTask, index * MS_ENTRE_MARCADORES)
                }

                Log.d(TAG, "Radares: ${nuevos.size} total | +${toAdd.size} nuevos | -${idsToRemove.size} borrados")
            }
        }
    }

    /** Llamar desde liberar() del MapManager. */
    fun liberar() {
        scope.cancel()
        handler.post {
            pendientes.forEach { handler.removeCallbacks(it) }
            pendientes.clear()

            marcadores.values.forEach { it.remove() }
            marcadores.clear()

            // Señal de "destruido" para los Runnables escalonados pendientes
            icono = null

            // FIX GE8300: reciclar el bitmap ahora que Maps GL ya no puede
            // acceder a la textura (el mapa está destruido).
            bitmapIcono?.recycle()
            bitmapIcono = null
        }
    }

    // ── Icono 32×32 px ────────────────────────────────────────────────────
    // FIX GE8300: reducido de 48×48 a 32×32 para aliviar la presión de VRAM.
    // La GE8300 tiene bus de memoria compartido CPU/GPU; cada textura extra
    // compite con los tiles del mapa. A escala de zoom 18 la diferencia visual
    // entre 48 y 32 px es imperceptible.
    private fun crearIcono(): BitmapDescriptor {
        val size   = 32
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
            it.strokeWidth = 2f
            canvas.drawCircle(cx, cy, cx - 2f, it)
        }
        Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.color          = Color.WHITE
            it.textSize       = 14f
            it.textAlign      = Paint.Align.CENTER
            it.isFakeBoldText = true
            canvas.drawText("R", cx, cy + 5f, it)
        }

        // FIX GE8300: guardar referencia — NO reciclar aquí.
        // Ver comentario en bitmapIcono arriba.
        bitmapIcono = bitmap
        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }
}
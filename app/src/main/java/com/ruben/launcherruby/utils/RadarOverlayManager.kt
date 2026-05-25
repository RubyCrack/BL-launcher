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

/**
 * Responsabilidad única: mantener sincronizados los marcadores de radar
 * en el mapa usando diff incremental y añadido escalonado.
 * No sabe nada de HTTP ni de ciclo de vida del mapa.
 *
 * IMPORTANTE: llamar a inicializar() desde el UI thread (en onMapReady).
 *
 * OPTIMIZACIONES GE8300:
 *  - El bitmap del icono radar NO se recicla hasta liberar() — mismo motivo
 *    que el bitmap del coche en MapManager: fromBitmap() puede diferir la copia
 *    a textura y acceder al Bitmap tras el recycle(), corrompiendo la textura.
 *  - Icono reducido a 32×32 px (antes 48×48) para reducir presión de VRAM
 *    en la GE8300, cuyo bus de memoria es compartido con la CPU.
 */
class RadarOverlayManager {

    private val handler = Handler(Looper.getMainLooper())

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

    /** Aplica el resultado de una consulta al mapa. Puede llamarse desde cualquier hilo. */
    fun actualizar(map: GoogleMap, nuevos: List<RadarRepository.RadarInfo>) {
        val nuevosMap = nuevos.associateBy { it.id }

        handler.post {
            // 1. Eliminar los que ya no están en radio
            val idsToRemove = marcadores.keys.filter { it !in nuevosMap }
            idsToRemove.forEach { id ->
                marcadores[id]?.remove()
                marcadores.remove(id)
            }

            // 2. Identificar los realmente nuevos
            val toAdd = nuevosMap
                .filter { (id, _) -> id !in marcadores }
                .values
                .toList()

            val iconoLocal = icono ?: return@post

            // 3. Añadir escalonado para no saturar el UI thread
            toAdd.forEachIndexed { index, info ->
                val addMarkerTask = Runnable {
                    // Guard: liberar() puede haber limpiado el mapa antes de que
                    // este postDelayed dispare.
                    if (icono == null) return@Runnable

                    map.addMarker(
                        MarkerOptions()
                            .position(info.posicion)
                            .icon(iconoLocal)
                            .title(info.titulo)
                            .anchor(0.5f, 0.5f)
                            .zIndex(10f)
                    )?.let { marcadores[info.id] = it }
                }
                pendientes.add(addMarkerTask)
                handler.postDelayed(addMarkerTask, index * MS_ENTRE_MARCADORES)
            }

            Log.d(TAG,
                "Radares: ${nuevos.size} en radio | " +
                        "+${toAdd.size} añadidos | " +
                        "-${idsToRemove.size} eliminados"
            )
        }
    }

    /** Llamar desde liberar() del MapManager. */
    fun liberar() {
        // Post en el handler para ejecutar en el UI thread, después de cualquier
        // trabajo pendiente de actualizar(). Evita condición de carrera.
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
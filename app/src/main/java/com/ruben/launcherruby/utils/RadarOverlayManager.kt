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
 */
class RadarOverlayManager {

    private val handler = Handler(Looper.getMainLooper())

    // FIX 1 & 4: Plain list — all access is confined to the UI thread (handler.post /
    // postDelayed / liberar runs removeCallbacks then posts a clear, so there is
    // never cross-thread mutation). No need for synchronizedList; using an ArrayDeque
    // gives O(1) removal from the front and we clear en-bloc in liberar().
    private val pendientes = mutableListOf<Runnable>()

    // FIX 2: marcadores is only ever touched inside handler.post/postDelayed, so
    // single-threaded access is guaranteed — no extra synchronisation needed.
    private val marcadores = mutableMapOf<Long, Marker>()

    // Icono creado en inicializar() — siempre en el UI thread
    private var icono: BitmapDescriptor? = null

    companion object {
        // FIX GE8300: 150 ms en lugar de 50 ms entre marcadores.
        // addMarker() en Maps GL es O(log n) y ejecuta en el UI thread; con 50 ms y
        // 10+ radares se encolan ~10 posts en 500 ms solapándose con el throttle de
        // cámara y el reloj de progreso, produciendo jank perceptible. A 150 ms los
        // marcadores aparecen escalonados de forma suave sin saturar el render thread.
        private const val MS_ENTRE_MARCADORES = 150L
        private const val TAG                 = "RadarOverlayManager"
    }

    /** Llamar desde onMapReady (UI thread garantizado). */
    fun inicializar() {
        icono = crearIcono()
    }

    /** Aplica el resultado de una consulta al mapa. Puede llamarse desde cualquier hilo. */
    fun actualizar(map: GoogleMap, nuevos: List<RadarRepository.RadarInfo>) {
        // Build the lookup map on the calling thread — this is a pure transformation
        // of the immutable [nuevos] list, so it is safe outside the handler.
        val nuevosMap = nuevos.associateBy { it.id }

        handler.post {
            // 1. Eliminar los que ya no están en radio
            val idsEliminar = marcadores.keys.filter { it !in nuevosMap }
            idsEliminar.forEach { id ->
                marcadores[id]?.remove()
                marcadores.remove(id)
            }

            // 2. Identificar los realmente nuevos
            val aAñadir = nuevosMap
                .filter { (id, _) -> id !in marcadores }
                .values
                .toList()

            val iconoLocal = icono ?: return@post

            // 3. Añadir escalonado para no saturar el UI thread
            aAñadir.forEachIndexed { index, info ->
                val r = Runnable {
                    // Guard: liberar() may have cleared the map between the time
                    // postDelayed was scheduled and when it fires.
                    if (icono == null) return@Runnable

                    map.addMarker(
                        MarkerOptions()
                            .position(info.posicion)
                            .icon(iconoLocal)
                            .title(info.titulo)
                            .anchor(0.5f, 0.5f)
                            .zIndex(10f)
                    )?.let { marcadores[info.id] = it }

                    // FIX 4: O(1) removal — we track the runnable by index in
                    // [pendientes], but since we clear the whole list in liberar()
                    // and postDelayed guarantees serial UI-thread execution, the
                    // simplest correct approach is to not maintain [pendientes] as
                    // a lookup structure at all: we only need it to cancel pending
                    // work in liberar(). Removal after execution is unnecessary.
                }
                pendientes.add(r)
                handler.postDelayed(r, index * MS_ENTRE_MARCADORES)
            }

            Log.d(TAG,
                "Radares: ${nuevos.size} en radio | " +
                        "+${aAñadir.size} añadidos | " +
                        "-${idsEliminar.size} eliminados"
            )
        }
    }

    /** Llamar desde liberar() del MapManager. */
    fun liberar() {
        // FIX 1 & 2: post the cleanup onto the handler so it runs on the UI thread,
        // after any already-queued work. This prevents liberar() from racing with a
        // pending handler.post from actualizar() that is still in flight.
        handler.post {
            pendientes.forEach { handler.removeCallbacks(it) }
            pendientes.clear()

            marcadores.values.forEach { it.remove() }
            marcadores.clear()

            // FIX 3: Signal that the overlay has been torn down. crearIcono() sets
            // icono to a non-null value; setting it null here acts as the "destroyed"
            // flag checked inside the staggered Runnables above, AND allows the
            // underlying Bitmap to be garbage-collected (BitmapDescriptorFactory
            // keeps its own copy internally, so there is no double-free risk).
            icono = null
        }
    }

    // ── Icono 48×48 px (reducido de 64 para ahorrar VRAM en GE8300) ──
    private fun crearIcono(): BitmapDescriptor {
        val size   = 48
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
            it.textSize       = 22f
            it.textAlign      = Paint.Align.CENTER
            it.isFakeBoldText = true
            canvas.drawText("R", cx, cy + 8f, it)
        }

        // FIX 3: fromBitmap() copies the pixel data into a native GL texture.
        // The Java-side Bitmap is no longer needed after this call, so recycle
        // it immediately to release its backing heap allocation.
        val descriptor = BitmapDescriptorFactory.fromBitmap(bitmap)
        bitmap.recycle()
        return descriptor
    }
}
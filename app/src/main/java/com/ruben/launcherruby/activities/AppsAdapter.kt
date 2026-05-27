package com.ruben.launcherruby.activities

import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.utils.DispatcherProvider
import kotlinx.coroutines.*

/**
 * AppsAdapter v2.0 — AC8257 / PowerVR GE8300
 *
 * FIX-A  LruCache movido de companion a instancia.
 *        En companion el cache es estático y global: sobrevive a la destrucción
 *        de la Activity, acumula Drawables entre sesiones y nunca se limpia
 *        aunque el LowMemoryKiller presione. Como instancia, se libera junto
 *        con el adapter cuando la Activity muere. trimMemory() lo vacía bajo
 *        presión de RAM.
 *        Tamaño fijo conservador: 4 MB (suficiente para ~40 iconos de 48dp
 *        en ARGB_8888). El original calculaba 1/8 de maxMemory que en 1 GB
 *        eran hasta 16 MB solo para iconos.
 *
 * FIX-B  Listener de click registrado en onCreateViewHolder, no en onBindViewHolder.
 *        onBind se llama en cada reciclado; registrar el listener ahí crea
 *        un objeto lambda nuevo por cada bind (~apps.size veces al abrir el cajón).
 *        En onCreate se registra una sola vez y captura el ViewHolder por closure.
 *
 * FIX-C  Coroutine de carga lanzada desde Default, no desde mainImmediate.
 *        El original lanzaba en mainImmediate y luego saltaba a IO con withContext.
 *        mainImmediate ejecuta síncronamente en Main si ya estamos en Main
 *        (caso habitual en onBind), lo que significa que el scope.launch() y
 *        toda la infraestructura de coroutine se pagan en el hilo de UI antes
 *        de poder escapar a IO. Lanzar directamente en IO y despachar solo
 *        el setImageDrawable al Main al final es más limpio y no toca el
 *        Main Thread hasta que el icono está listo.
 *
 * FIX-D  onViewRecycled cancela el job activo.
 *        El original cancelaba en onBind (antes de lanzar el nuevo), pero si
 *        el RecyclerView recicla una vista sin reutilizarla inmediatamente
 *        (p.ej. scroll rápido fuera del pool), el job anterior sigue corriendo
 *        y puede escribir sobre un holder ya desconectado. onViewRecycled()
 *        garantiza cancelación en el momento exacto de reciclado.
 *
 * FIX-E  Animación de click simplificada.
 *        La animación de bounce encadenada original creaba dos ViewPropertyAnimator
 *        y dos Runnable por tap. En la GE8300 las animaciones de scale sobre
 *        ítems de RecyclerView sin hardware layer son costosas porque fuerzan
 *        redraw de la celda. Se reemplaza por un alpha flash (80 ms) que
 *        consigue el mismo feedback táctil sin mover geometría ni forzar
 *        redraw de vecinos.
 */
class AppsAdapter(
    private val apps: List<AppInfo>,
    private val scope: CoroutineScope,
    private val onAppClick: (AppInfo) -> Unit
) : RecyclerView.Adapter<AppsAdapter.ViewHolder>() {

    // FIX-A: instancia, no companion. 4 MB fijo conservador.
    // sizeOf devuelve KB: width * height * 4 bytes (ARGB_8888) / 1024
    private val iconCache = object : LruCache<String, Drawable>(4 * 1024) {
        override fun sizeOf(key: String, value: Drawable): Int {
            val w = value.intrinsicWidth.coerceAtLeast(1)
            val h = value.intrinsicHeight.coerceAtLeast(1)
            return (w * h * 4) / 1024
        }
    }

    /** Llamar desde Activity.onTrimMemory() para liberar bajo presión de RAM. */
    fun trimCache() { iconCache.evictAll() }

    // ── ViewHolder ────────────────────────────────────────────────────────

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.imgAppIcon)
        val name: TextView  = view.findViewById(R.id.txtAppName)
        var loadJob: Job?   = null

        init {
            // FIX-B: listener registrado una sola vez en construcción del VH.
            // La lambda captura `this` (ViewHolder) para acceder a adapterPosition
            // de forma segura sin capturar `app` directamente.
            itemView.setOnClickListener {
                val pos = adapterPosition
                if (pos == RecyclerView.NO_ID.toInt()) return@setOnClickListener
                val app = apps.getOrNull(pos) ?: return@setOnClickListener
                // FIX-E: alpha flash en lugar de scale bounce
                itemView.animate()
                    .alpha(0.5f)
                    .setDuration(80L)
                    .withEndAction {
                        itemView.animate().alpha(1f).setDuration(80L).start()
                        onAppClick(app)
                    }
                    .start()
            }
        }
    }

    // ── Adapter ───────────────────────────────────────────────────────────

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val app = apps[position]
        holder.name.text = app.label

        val cached = iconCache[app.packageName]
        if (cached != null) {
            holder.icon.setImageDrawable(cached)
            return
        }

        // Placeholder inmediato — sin parpadeo visible
        holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)

        // FIX-C: lanzar directamente en IO; Main solo para el set final
        holder.loadJob = scope.launch(DispatcherProvider.io) {
            val drawable = try {
                val pm = holder.itemView.context.applicationContext.packageManager
                pm.getApplicationIcon(app.packageName).also { d ->
                    iconCache.put(app.packageName, d)
                }
            } catch (_: Exception) { null }

            if (!isActive) return@launch
            withContext(DispatcherProvider.main) {
                if (!isActive) return@withContext
                holder.icon.setImageDrawable(
                    drawable ?: iconCache[app.packageName]
                    ?: holder.itemView.context.getDrawable(android.R.drawable.sym_def_app_icon)
                )
            }
        }
    }

    // FIX-D: cancelación garantizada en el momento de reciclado
    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.loadJob?.cancel()
        holder.loadJob = null
        // Limpiar la referencia al drawable para que GC pueda actuar
        // si el LruCache ya lo eviccionó bajo presión de RAM
        holder.icon.setImageDrawable(null)
    }

    override fun getItemCount(): Int = apps.size

    // Estable por packageName — permite al RecyclerView reutilizar vistas
    // correctamente y evita animaciones de cambio innecesarias
    override fun getItemId(position: Int): Long = apps[position].packageName.hashCode().toLong()
}
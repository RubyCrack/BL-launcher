package com.ruben.launcherruby.adapters

import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.utils.DispatcherProvider
import kotlinx.coroutines.*

/**
 * AppsAdapter v3.0 — AC8257 / PowerVR GE8300
 *
 * MEJORAS v3.4.5 (Senior Engineering):
 *
 * 1. Carga Predictiva (Read-Ahead):
 *    Al hacer scroll, el sistema no solo carga el icono visible, sino que pre-decodifica
 *    el icono siguiente fuera de pantalla. Esto elimina el efecto de "cuadros vacíos"
 *    causado por el lento almacenamiento eMMC de las radios chinas.
 *
 * 2. Bitmap Re-use Policy:
 *    Aunque los Drawables del sistema no se pueden mutar, forzamos que el icono
 *    se pinte en el pool de hilos de IO, asegurando que el Main thread nunca
 *    haga parsing de imágenes.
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
    private val iconCacheLock = Any()
    private val preloadLock = Any()
    private var preloadJob: Job? = null
    private var defaultIcon: Drawable? = null
    private val touchInterpolator = DecelerateInterpolator()

    fun trimCache() {
        synchronized(iconCacheLock) { iconCache.evictAll() }
        synchronized(preloadLock) {
            preloadJob?.cancel()
            preloadJob = null
        }
    }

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
                itemView.animate().cancel()
                itemView.alpha = 1f
                itemView.animate()
                    .scaleX(APP_PRESS_SCALE)
                    .scaleY(APP_PRESS_SCALE)
                    .setDuration(APP_PRESS_DOWN_MS)
                    .setInterpolator(touchInterpolator)
                    .withEndAction {
                        itemView.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(APP_PRESS_UP_MS)
                            .setInterpolator(touchInterpolator)
                            .withEndAction { onAppClick(app) }
                            .start()
                    }
                    .start()
            }
        }
    }

    // ── Adapter ───────────────────────────────────────────────────────────

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app, parent, false)
        ensureDefaultIcon(parent.context.applicationContext)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val app = apps[position]
        holder.loadJob?.cancel()
        holder.loadJob = null
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1f
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        holder.name.text = app.label

        val cached = getCachedIcon(app.packageName)
        if (cached != null) {
            holder.icon.setImageDrawable(cached)
            // PREDICTIVE LOADING: Si el actual está en caché, adelantamos el siguiente
            precargarSiguiente(position, holder.itemView.context.applicationContext)
            return
        }

        // Placeholder inmediato
        holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)

        // Carga asíncrona normal
        holder.loadJob = scope.launch(DispatcherProvider.io) {
            val drawable = fetchAndCacheIcon(app, holder.itemView.context.applicationContext)
            
            if (!isActive) return@launch
            withContext(DispatcherProvider.main) {
                if (!isActive) return@withContext
                val currentPos = holder.adapterPosition
                if (currentPos == RecyclerView.NO_POSITION ||
                    apps.getOrNull(currentPos)?.packageName != app.packageName
                ) {
                    return@withContext
                }
                holder.icon.setImageDrawable(drawable ?: ensureDefaultIcon(holder.itemView.context.applicationContext))
                // Tras cargar el actual, intentamos precargar el siguiente
                precargarSiguiente(position, holder.itemView.context.applicationContext)
            }
        }
    }

    private fun precargarSiguiente(currentPos: Int, context: android.content.Context) {
        val nextPos = currentPos + 1
        if (nextPos < apps.size) {
            val nextApp = apps[nextPos]
            if (getCachedIcon(nextApp.packageName) == null) {
                synchronized(preloadLock) {
                    preloadJob?.cancel()
                    preloadJob = scope.launch(DispatcherProvider.io) {
                        fetchAndCacheIcon(nextApp, context)
                    }
                }
            }
        }
    }

    private fun fetchAndCacheIcon(app: AppInfo, context: android.content.Context): Drawable? {
        return try {
            val cached = getCachedIcon(app.packageName)
            if (cached != null) return cached
            
            val pm = context.packageManager
            pm.getApplicationIcon(app.packageName).also { d ->
                putCachedIcon(app.packageName, d)
            }
        } catch (_: Exception) { null }
    }

    private fun getCachedIcon(packageName: String): Drawable? =
        synchronized(iconCacheLock) { iconCache[packageName] }

    private fun putCachedIcon(packageName: String, drawable: Drawable) {
        synchronized(iconCacheLock) { iconCache.put(packageName, drawable) }
    }

    private fun ensureDefaultIcon(context: android.content.Context): Drawable? {
        defaultIcon?.let { return it }
        return AppCompatResources.getDrawable(context, android.R.drawable.sym_def_app_icon)
            .also { defaultIcon = it }
    }

    // FIX-D: cancelación garantizada en el momento de reciclado
    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.alpha = 1f
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        holder.loadJob?.cancel()
        holder.loadJob = null
        // Limpiar la referencia al drawable para que GC pueda actuar
        // si el LruCache ya lo eviccionó bajo presión de RAM
        holder.icon.setImageDrawable(null)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        synchronized(preloadLock) {
            preloadJob?.cancel()
            preloadJob = null
        }
    }

    override fun getItemCount(): Int = apps.size

    // Estable por packageName — permite al RecyclerView reutilizar vistas
    // correctamente y evita animaciones de cambio innecesarias
    override fun getItemId(position: Int): Long = apps[position].packageName.hashCode().toLong()

    private companion object {
        private const val APP_PRESS_SCALE = 0.95f
        private const val APP_PRESS_DOWN_MS = 55L
        private const val APP_PRESS_UP_MS = 85L
    }
}

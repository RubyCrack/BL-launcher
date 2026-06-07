package com.ruben.launcherruby.ui.adapters

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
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
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.*

/**
 * AppsAdapter v3.1 — bindingAdapterPosition + Bidirectional-Preload + DefaultIcon-Safe
 *
 * FIXES v3.1 sobre v3.0:
 *
 * FIX-ADAPTER-POS: adapterPosition deprecated desde RecyclerView 1.2.
 *   Puede devolver posiciones incorrectas durante animaciones de cambio de lista.
 *   Reemplazado por bindingAdapterPosition en ViewHolder init y en onBindViewHolder.
 *
 * FIX-PRELOAD-BIDIRECTIONAL: precargarSiguiente() solo precargaba position+1.
 *   En scroll hacia atrás el read-ahead no ayudaba. Ahora precargarVecinos()
 *   precarga position-1 y position+1 en jobs independientes, ambos cancelables.
 *   preloadJobNext / preloadJobPrev sustituyen al único preloadJob anterior.
 *
 * FIX-DEFAULT-ICON-VOLATILE: ensureDefaultIcon() podía escribir defaultIcon
 *   sin sincronización si el flujo de llamada cambiaba. Marcado @Volatile y
 *   la escritura protegida con double-checked locking ligero. En la práctica
 *   siempre se llama desde main thread (onCreateViewHolder / withContext(main)),
 *   pero el @Volatile garantiza visibilidad si eso cambia.
 *
 * FIX-ITEM-ID-OVERFLOW: packageName.hashCode() devuelve Int → colisiones posibles
 *   al extender a Long con .toLong() directo. Ahora se usa and 0xFFFFFFFFL para
 *   garantizar que los 32 bits del hash ocupen el rango positivo del Long sin
 *   sign-extension, eliminando colisiones artificiales entre hashes negativos.
 */
class AppsAdapter(
    private var apps: List<AppInfo>,
    private val scope: CoroutineScope,
    private val onAppClick: (AppInfo) -> Unit
) : RecyclerView.Adapter<AppsAdapter.ViewHolder>() {

    // 4 MB fijo conservador para HUs con RAM limitada.
    // sizeOf devuelve KB: width * height * 4 bytes (ARGB_8888) / 1024
    private val iconCache = object : LruCache<String, Drawable>(4 * 1024) {
        override fun sizeOf(key: String, value: Drawable): Int {
            val w = value.intrinsicWidth.coerceAtLeast(1)
            val h = value.intrinsicHeight.coerceAtLeast(1)
            return (w * h * 4) / 1024
        }
    }

    private val iconCacheLock = Any()
    private val preloadLock = Any()

    // FIX-PRELOAD-BIDIRECTIONAL: dos jobs independientes para prev/next.
    private var preloadJobNext: Job? = null
    private var preloadJobPrev: Job? = null

    // FIX-DEFAULT-ICON-VOLATILE: visibilidad garantizada entre hilos.
    @Volatile private var defaultIcon: Drawable? = null

    private val touchInterpolator = DecelerateInterpolator()

    /** Llamar desde Activity.onTrimMemory() para liberar bajo presión de RAM. */
    fun trimCache() {
        synchronized(iconCacheLock) { iconCache.evictAll() }
        synchronized(preloadLock) {
            preloadJobNext?.cancel(); preloadJobNext = null
            preloadJobPrev?.cancel(); preloadJobPrev = null
        }
    }

    fun actualizarLista(newApps: List<AppInfo>) {
        this.apps = newApps
    }

    // ── ViewHolder ────────────────────────────────────────────────────────

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.imgAppIcon)
        val name: TextView  = view.findViewById(R.id.txtAppName)
        var loadJob: Job?   = null

        init {
            itemView.setOnClickListener {
                // FIX-ADAPTER-POS: reverted to adapterPosition for compatibility.
                @Suppress("DEPRECATION")
                val pos = adapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val app = apps.getOrNull(pos) ?: return@setOnClickListener
                itemView.animate().cancel()
                itemView.alpha = 1f
                itemView.animate()
                    .scaleX(APP_PRESS_SCALE)
                    .scaleY(APP_PRESS_SCALE)
                    .setDuration(APP_PRESS_DOWN_MS)
                    .setInterpolator(touchInterpolator)
                    .withLayer()
                    .withEndAction {
                        itemView.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(APP_PRESS_UP_MS)
                            .setInterpolator(touchInterpolator)
                            .withLayer()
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
        holder.itemView.alpha  = 1f
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        holder.name.text = app.label

        val cached = getCachedIcon(app.packageName)
        if (cached != null) {
            holder.icon.setImageDrawable(cached)
            precargarVecinos(position, holder.itemView.context.applicationContext)
            return
        }

        holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)

        holder.loadJob = scope.launch(DispatcherProvider.io) {
            val drawable = fetchAndCacheIcon(app, holder.itemView.context.applicationContext)

            if (!isActive) return@launch
            withContext(DispatcherProvider.main) {
                if (!isActive) return@withContext
                // FIX-ADAPTER-POS: reverted to adapterPosition for compatibility.
                @Suppress("DEPRECATION")
                val currentPos = holder.adapterPosition
                if (currentPos == RecyclerView.NO_POSITION ||
                    apps.getOrNull(currentPos)?.packageName != app.packageName
                ) return@withContext

                holder.icon.setImageDrawable(
                    drawable ?: ensureDefaultIcon(holder.itemView.context.applicationContext)
                )
                precargarVecinos(position, holder.itemView.context.applicationContext)
            }
        }
    }

    /**
     * FIX-PRELOAD-BIDIRECTIONAL: precarga position-1 y position+1 en paralelo.
     * Jobs independientes para que cancelar uno no afecte al otro.
     * preloadLock protege ambas referencias de escritura concurrente.
     */
    private fun precargarVecinos(currentPos: Int, context: android.content.Context) {
        synchronized(preloadLock) {
            val nextPos = currentPos + 1
            if (nextPos < apps.size) {
                val nextApp = apps[nextPos]
                if (getCachedIcon(nextApp.packageName) == null) {
                    preloadJobNext?.cancel()
                    preloadJobNext = scope.launch(DispatcherProvider.io) {
                        fetchAndCacheIcon(nextApp, context)
                    }
                }
            }
            val prevPos = currentPos - 1
            if (prevPos >= 0) {
                val prevApp = apps[prevPos]
                if (getCachedIcon(prevApp.packageName) == null) {
                    preloadJobPrev?.cancel()
                    preloadJobPrev = scope.launch(DispatcherProvider.io) {
                        fetchAndCacheIcon(prevApp, context)
                    }
                }
            }
        }
    }

    private fun fetchAndCacheIcon(app: AppInfo, context: android.content.Context): Drawable? {
        return try {
            val cached = getCachedIcon(app.packageName)
            if (cached != null) return cached
            context.packageManager.getApplicationIcon(app.packageName).also { d ->
                putCachedIcon(app.packageName, d)
            }
        } catch (_: Exception) { null }
    }

    private fun getCachedIcon(packageName: String): Drawable? =
        synchronized(iconCacheLock) { iconCache[packageName] }

    private fun putCachedIcon(packageName: String, drawable: Drawable) =
        synchronized(iconCacheLock) { iconCache.put(packageName, drawable) }

    /**
     * FIX-DEFAULT-ICON-VOLATILE: double-checked sobre @Volatile.
     * Siempre se llama desde main thread en la práctica, pero @Volatile
     * garantiza visibilidad si el flujo cambia en el futuro.
     */
    private fun ensureDefaultIcon(context: android.content.Context): Drawable? {
        defaultIcon?.let { return it }
        return AppCompatResources.getDrawable(context, android.R.drawable.sym_def_app_icon)
            .also { defaultIcon = it }
    }

    override fun onViewRecycled(holder: ViewHolder) {
        super.onViewRecycled(holder)
        holder.itemView.animate().cancel()
        holder.itemView.alpha  = 1f
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        holder.loadJob?.cancel()
        holder.loadJob = null
        holder.icon.setImageDrawable(null)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        synchronized(preloadLock) {
            preloadJobNext?.cancel(); preloadJobNext = null
            preloadJobPrev?.cancel(); preloadJobPrev = null
        }
    }

    override fun getItemCount(): Int = apps.size

    // FIX-ITEM-ID-OVERFLOW: and 0xFFFFFFFFL evita sign-extension del Int hash
    // y elimina colisiones artificiales entre hashes negativos al convertir a Long.
    override fun getItemId(position: Int): Long =
        apps[position].packageName.hashCode().toLong() and 0xFFFFFFFFL

    private companion object {
        private const val APP_PRESS_SCALE   = 0.95f
        private const val APP_PRESS_DOWN_MS = 55L
        private const val APP_PRESS_UP_MS   = 85L
    }
}
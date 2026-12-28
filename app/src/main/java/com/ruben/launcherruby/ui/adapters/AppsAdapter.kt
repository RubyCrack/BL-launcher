package com.ruben.launcherruby.ui.adapters

import android.content.ComponentName
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.ListAdapter
import com.ruben.launcherruby.R
import com.ruben.launcherruby.models.AppInfo
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.AppIconCache
import kotlinx.coroutines.*

/**
 * AppsAdapter v4.0 — caché de iconos a nivel de proceso ([AppIconCache]).
 *
 * v4.0 simplifica drásticamente v3.1: la LruCache, los dos jobs de preload prev/next, el
 * double-checked locking del icono por defecto y el fetch/cache propios se sustituyen por
 * [AppIconCache], que sobrevive a la recreación de la Activity (reabrir el cajón ya no
 * re-pide los iconos) y los carga a densidad alta (nítidos en la radio real). El adapter
 * vuelve a su único trabajo: enlazar datos y disparar la carga asíncrona por celda.
 *
 * Se retira el preload manual de vecinos: en un grid de 4 columnas position±1 casi siempre
 * ya está en pantalla, y RecyclerView ya prefetch-ea filas fuera de vista. Con la caché de
 * proceso caliente, el read-ahead manual solo añadía churn de corrutinas.
 *
 * FIX-ADAPTER-POS / FIX-ITEM-ID-OVERFLOW se conservan (ver onBindViewHolder / getItemId).
 */
class AppsAdapter(
    apps: List<AppInfo>,
    private val scope: CoroutineScope,
    private val animationsEnabled: () -> Boolean = { true },
    private val onAppLongClick: ((AppInfo) -> Unit)? = null,
    initialStyle: TileStyle? = null,
    private val onAppClick: (AppInfo) -> Unit
) : ListAdapter<AppInfo, AppsAdapter.ViewHolder>(AppInfo.DIFF_CALLBACK) {

    data class TileStyle(val textColor: Int, val tileFill: Int, val tileStroke: Int)

    private val touchInterpolator = com.ruben.launcherruby.ui.common.UiMotionInterpolators.decelerate
    private var tileStyle: TileStyle? = initialStyle

    init {
        setHasStableIds(true)
        submitList(apps)
    }

    fun updateStyle(style: TileStyle) {
        if (tileStyle == style) return
        tileStyle = style
        if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_STYLE)
    }

    // ── ViewHolder ────────────────────────────────────────────────────────

    inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.imgAppIcon)
        val name: TextView  = view.findViewById(R.id.txtAppName)
        var loadJob: Job?   = null
        var appliedStyle: TileStyle? = null
        var tileBackground: GradientDrawable? = null

        init {
            itemView.setOnClickListener {
                // FIX-ADAPTER-POS: reverted to adapterPosition for compatibility.
                @Suppress("DEPRECATION")
                val pos = adapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val app = currentList.getOrNull(pos) ?: return@setOnClickListener
                // Launch now; navigation must not depend on an animation completion callback.
                onAppClick(app)
                itemView.animate().cancel()
                itemView.alpha = 1f
                if (!animationsEnabled() || !android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    itemView.scaleX = 1f; itemView.scaleY = 1f
                    return@setOnClickListener
                }
                itemView.animate()
                    .scaleX(APP_PRESS_SCALE)
                    .scaleY(APP_PRESS_SCALE)
                    .setDuration(APP_PRESS_DOWN_MS)
                    .setInterpolator(touchInterpolator)
                    .withEndAction {
                        if (!itemView.isAttachedToWindow) return@withEndAction
                        itemView.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(APP_PRESS_UP_MS)
                            .setInterpolator(touchInterpolator)
                            .start()
                    }
                    .start()
            }
            onAppLongClick?.let { onLongClick ->
                itemView.setOnLongClickListener {
                    @Suppress("DEPRECATION")
                    val pos = adapterPosition
                    if (pos == RecyclerView.NO_POSITION) return@setOnLongClickListener false
                    val app = currentList.getOrNull(pos) ?: return@setOnLongClickListener false
                    onLongClick(app)
                    true
                }
            }
            androidx.core.view.ViewCompat.setAccessibilityDelegate(
                itemView,
                object : androidx.core.view.AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(
                        host: View,
                        info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat
                    ) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.Button::class.java.name
                        if (onAppLongClick != null) {
                            info.addAction(
                                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat(
                                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.ACTION_LONG_CLICK,
                                    "Información de la aplicación"
                                )
                            )
                        }
                    }
                }
            )
        }
    }

    // ── Adapter ───────────────────────────────────────────────────────────

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it == PAYLOAD_STYLE }) {
            applyTileStyle(holder)
            return
        }
        onBindViewHolder(holder, position)
    }

    private fun applyTileStyle(holder: ViewHolder) {
        tileStyle?.let { style ->
            if (holder.appliedStyle != style) {
                holder.appliedStyle = style
                holder.name.setTextColor(style.textColor)
                val density = holder.itemView.resources.displayMetrics.density
                val bg = holder.tileBackground ?: GradientDrawable().also {
                    it.cornerRadius = 20f * density
                    holder.tileBackground = it
                }
                bg.setColor(style.tileFill)
                bg.setStroke((density + 0.5f).toInt().coerceAtLeast(1), style.tileStroke)
                holder.icon.background = bg
            }
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val app = getItem(position)
        val component = ComponentName(app.packageName, app.activityName)
        holder.loadJob?.cancel()
        holder.loadJob = null
        holder.itemView.animate().cancel()
        holder.itemView.alpha  = 1f
        holder.itemView.scaleX = 1f
        holder.itemView.scaleY = 1f
        holder.name.text = app.label
        applyTileStyle(holder)

        // Camino rápido: caché de proceso caliente → icono nítido al instante, sin IO ni corrutina.
        val cached = AppIconCache[component]
        if (cached != null) {
            holder.icon.setImageDrawable(cached)
            return
        }

        holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)

        val appContext = holder.itemView.context.applicationContext
        holder.loadJob = scope.launch(DispatcherProvider.iconLoader) {
            val drawable = try {
                AppIconCache.load(appContext, component)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

            if (!isActive) return@launch
            withContext(DispatcherProvider.main) {
                // FIX-ADAPTER-POS: reverted to adapterPosition for compatibility.
                @Suppress("DEPRECATION")
                val currentPos = holder.adapterPosition
                if (currentPos == RecyclerView.NO_POSITION ||
                    currentList.getOrNull(currentPos)?.isSameComponent(app) != true
                ) return@withContext

                if (drawable != null) holder.icon.setImageDrawable(drawable)
                else holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)
            }
        }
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

    // Stable ID combines the package and activity 32-bit hashes into one Long.
    override fun getItemId(position: Int): Long =
        getItem(position).componentStableId()

    private companion object {
        private const val APP_PRESS_SCALE   = 0.95f
        private const val APP_PRESS_DOWN_MS = 80L
        private const val APP_PRESS_UP_MS   = 85L
        private const val PAYLOAD_STYLE     = "style"
    }
}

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
 * AppsAdapter — Optimizado para AC8257 (Hardware limitado)
 * 
 * Mejoras aplicadas:
 *  1. Carga asíncrona de iconos: ya no se bloquea el main thread al hacer scroll.
 *  2. LruCache de iconos: evita re-procesar iconos ya vistos, reduciendo uso de CPU.
 *  3. Sin retención de Drawable en AppInfo: reduce el consumo de RAM base drásticamente.
 */
class AppsAdapter(
    private val apps: List<AppInfo>,
    private val onAppClick: (AppInfo) -> Unit
) : RecyclerView.Adapter<AppsAdapter.ViewHolder>() {

    companion object {
        // Cache de iconos (1/8 de la memoria disponible para apps, aprox 10-20MB)
        private val maxMemory = (Runtime.getRuntime().maxMemory() / 1024).toInt()
        private val cacheSize = maxMemory / 8
        private val iconCache = object : LruCache<String, Drawable>(cacheSize) {
            override fun sizeOf(key: String, value: Drawable): Int {
                // Estimación simple del tamaño en KB
                return (value.intrinsicWidth * value.intrinsicHeight * 4) / 1024
            }
        }
    }

    private val adapterScope = CoroutineScope(SupervisorJob() + DispatcherProvider.mainImmediate)

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.imgAppIcon)
        val name: TextView  = view.findViewById(R.id.txtAppName)
        var loadJob: Job? = null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val app = apps[position]
        holder.name.text = app.label
        
        // Cancelar cualquier carga previa para este ViewHolder reciclado
        holder.loadJob?.cancel()
        
        // 1. Intentar sacar del cache
        val cachedIcon = iconCache[app.packageName]
        if (cachedIcon != null) {
            holder.icon.setImageDrawable(cachedIcon)
        } else {
            // 2. Placeholder mientras carga
            holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)
            
            // 3. Cargar asíncronamente
            holder.loadJob = adapterScope.launch {
                val icon = withContext(DispatcherProvider.io) {
                    try {
                        val pm = holder.itemView.context.packageManager
                        pm.getApplicationIcon(app.packageName).also {
                            iconCache.put(app.packageName, it)
                        }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (isActive) {
                    val finalIcon = icon ?: androidx.appcompat.content.res.AppCompatResources.getDrawable(
                        holder.itemView.context, 
                        android.R.drawable.sym_def_app_icon
                    )
                    holder.icon.setImageDrawable(finalIcon)
                }
            }
        }

        holder.itemView.setOnClickListener { view ->
            view.isClickable = false
            view.animate()
                .scaleX(0.9f).scaleY(0.9f)
                .setDuration(80)
                .withEndAction {
                    view.animate()
                        .scaleX(1f).scaleY(1f)
                        .setDuration(80)
                        .withEndAction {
                            view.isClickable = true
                            onAppClick(app)
                        }
                        .start()
                }
                .start()
        }
    }

    override fun getItemCount() = apps.size

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        adapterScope.cancel()
    }
}

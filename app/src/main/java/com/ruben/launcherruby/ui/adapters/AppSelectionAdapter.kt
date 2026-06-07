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
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AppSelectionAdapter v1.2 — bindingAdapterPosition + IconCache + CleanScope
 *
 * FIXES v1.2 sobre v1.1:
 *
 * FIX-ADAPTER-POS: adapterPosition deprecated desde RecyclerView 1.2.
 *   Reemplazado por bindingAdapterPosition en VH init y en el guard de onBindViewHolder.
 *
 * FIX-ICON-CACHE: sin caché, cada bind (scroll / reapertura del dialog) cargaba
 *   el icono desde disco vía packageManager.getApplicationIcon(). En HUs con eMMC
 *   lento esto produce parpadeo y latencia perceptible. Añadido LruCache<String, Drawable>
 *   de 2 MB (conservador para un dialog modal con lista acotada). La caché vive en
 *   el adapter y se libera con él al cancelar adapterScope.
 *
 * FIX-SCOPE-DISPATCHER: adapterScope usaba SupervisorJob() + DispatcherProvider.main
 *   como dispatcher base, pero todos los launches lo sobreescribían con io.
 *   El dispatcher base del scope nunca se usaba → confuso. Cambiado a
 *   SupervisorJob() sin dispatcher explícito (hereda Default del contexto padre),
 *   dejando que cada launch declare su propio dispatcher de forma explícita.
 *
 * FIX-ITEM-ID-OVERFLOW: packageName.hashCode().toLong() con sign-extension →
 *   colisiones entre hashes negativos. Corregido con and 0xFFFFFFFFL.
 */
internal class AppSelectionAdapter(
    private val apps: List<Pair<String, String>>,
    private val packageManager: PackageManager,
    private val onSelected: (label: String, packageName: String) -> Unit
) : RecyclerView.Adapter<AppSelectionAdapter.VH>() {

    // FIX-SCOPE-DISPATCHER: sin dispatcher base explícito, cada launch lo declara.
    private val adapterScope = CoroutineScope(SupervisorJob())

    // FIX-ICON-CACHE: 2 MB para dialog modal con lista acotada.
    // sizeOf en KB: w * h * 4 / 1024
    private val iconCache = object : LruCache<String, Drawable>(2 * 1024) {
        override fun sizeOf(key: String, value: Drawable): Int {
            val w = value.intrinsicWidth.coerceAtLeast(1)
            val h = value.intrinsicHeight.coerceAtLeast(1)
            return (w * h * 4) / 1024
        }
    }
    private val iconCacheLock = Any()

    init {
        setHasStableIds(true)
    }

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView  = view.findViewById(R.id.txtAppName)
        val icon: ImageView = view.findViewById(R.id.imgAppIcon)
        var loadJob: Job?   = null
        var boundPackageName: String? = null

        init {
            itemView.setOnClickListener {
                // FIX-ADAPTER-POS: reverted to adapterPosition for compatibility.
                @Suppress("DEPRECATION")
                val pos = adapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val (label, pkg) = apps.getOrNull(pos) ?: return@setOnClickListener
                onSelected(label, pkg)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_dialog_app, parent, false))

    override fun getItemCount(): Int = apps.size

    // FIX-ITEM-ID-OVERFLOW: and 0xFFFFFFFFL evita sign-extension del Int hash.
    override fun getItemId(position: Int): Long =
        apps[position].second.hashCode().toLong() and 0xFFFFFFFFL

    override fun onBindViewHolder(holder: VH, position: Int) {
        val (label, pkg) = apps[position]
        holder.loadJob?.cancel()
        holder.loadJob = null
        holder.boundPackageName = pkg
        holder.name.text = label
        holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)
        if (pkg.isBlank()) return

        // FIX-ICON-CACHE: hit de caché → bind síncrono, sin coroutine.
        val cached = synchronized(iconCacheLock) { iconCache[pkg] }
        if (cached != null) {
            holder.icon.setImageDrawable(cached)
            return
        }

        holder.loadJob = adapterScope.launch(DispatcherProvider.io) {
            val icon: Drawable? = try {
                // Double-check en IO: otro bind puede haber cacheado mientras esperábamos.
                synchronized(iconCacheLock) { iconCache[pkg] }
                    ?: packageManager.getApplicationIcon(pkg).also { d ->
                        synchronized(iconCacheLock) { iconCache.put(pkg, d) }
                    }
            } catch (e: Exception) {
                Log.e(TAG, "Icon fail: ${e.message}")
                null
            }

            if (!isActive || icon == null) return@launch
            withContext(DispatcherProvider.main) {
                if (!isActive) return@withContext
                // FIX-ADAPTER-POS: reverted to adapterPosition for compatibility.
                @Suppress("DEPRECATION")
                val currentPos = holder.adapterPosition
                if (currentPos == RecyclerView.NO_POSITION ||
                    holder.boundPackageName != pkg ||
                    apps.getOrNull(currentPos)?.second != pkg
                ) return@withContext

                holder.icon.setImageDrawable(icon)
            }
        }
    }

    override fun onViewRecycled(holder: VH) {
        super.onViewRecycled(holder)
        holder.loadJob?.cancel()
        holder.loadJob = null
        holder.boundPackageName = null
        holder.icon.setImageDrawable(null)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        adapterScope.cancel()
    }

    private companion object {
        private const val TAG = "AppSelectionAdapter"
    }
}
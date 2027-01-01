package com.ruben.launcherruby.ui.adapters

import android.graphics.drawable.Drawable
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.apps.AppIconCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AppSelectionAdapter v1.3 — AppIconCache + CleanScope + Stable IDs
 */
internal class AppSelectionAdapter(
    private val apps: List<Pair<String, String>>,
    private val onSelected: (label: String, packageName: String) -> Unit
) : RecyclerView.Adapter<AppSelectionAdapter.VH>() {

    private val adapterScope = CoroutineScope(SupervisorJob())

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

    override fun getItemId(position: Int): Long =
        AppSelectionIdPolicy.stableIdForPackage(apps[position].second)

    override fun onBindViewHolder(holder: VH, position: Int) {
        val (label, pkg) = apps[position]
        holder.loadJob?.cancel()
        holder.loadJob = null
        holder.boundPackageName = pkg
        holder.name.text = label
        if (pkg.isBlank()) {
            holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)
            return
        }

        val cached = AppIconCache[pkg]
        if (cached != null) {
            holder.icon.setImageDrawable(cached)
            return
        }

        holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)

        val appContext = holder.itemView.context.applicationContext
        holder.loadJob = adapterScope.launch(DispatcherProvider.iconLoader) {
            val icon: Drawable? = try {
                AppIconCache.load(appContext, pkg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Icon fail: ${e.message}")
                null
            }

            if (!isActive || icon == null) return@launch
            withContext(DispatcherProvider.main) {
                if (!isActive) return@withContext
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

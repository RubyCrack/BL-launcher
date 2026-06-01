package com.ruben.launcherruby.adapters

import android.content.pm.PackageManager
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R

internal class AppSelectionAdapter(
    private val apps: List<Pair<String, String>>,
    private val packageManager: PackageManager,
    private val onSelected: (label: String, packageName: String) -> Unit
) : RecyclerView.Adapter<AppSelectionAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.txtAppName)
        val icon: ImageView = view.findViewById(R.id.imgAppIcon)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_dialog_app, parent, false))

    override fun getItemCount(): Int = apps.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val (label, pkg) = apps[position]
        holder.name.text = label
        try {
            holder.icon.setImageDrawable(packageManager.getApplicationIcon(pkg))
        } catch (e: Exception) {
            Log.e(TAG, "Icon fail: ${e.message}")
        }
        holder.itemView.setOnClickListener { onSelected(label, pkg) }
    }

    private companion object {
        private const val TAG = "AppSelectionAdapter"
    }
}

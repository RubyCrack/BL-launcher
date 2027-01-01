package com.ruben.launcherruby.ui.adapters

import android.content.res.ColorStateList
import android.graphics.Color
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.ui.settings.SettingsPalette
import com.ruben.launcherruby.ui.settings.SettingsPalettePolicy

/** Displays nearby access points; DiffUtil owns their SSID/BSSID identity. */
@Suppress("DEPRECATION")
internal class WifiAdapter(
    private var redes: List<ScanResult>,
    ssidConectado: String?,
    bssidConectado: String? = null,
    private val onClick: (ScanResult) -> Unit
) : RecyclerView.Adapter<WifiAdapter.VH>() {
    private var connected = redes.connectedNetwork(ssidConectado, bssidConectado)

    private fun List<ScanResult>.connectedNetwork(rawSsid: String?, bssid: String?): ScanResult? {
        val ssid = rawSsid?.removeSurrounding("\"")?.takeUnless { it == WifiManager.UNKNOWN_SSID }
        val address = bssid?.takeUnless { it.isBlank() || it == "02:00:00:00:00:00" }
        return if (address != null) singleOrNull { address.equals(it.BSSID, ignoreCase = true) }
        else singleOrNull { ssid != null && it.SSID == ssid }
    }

    inner class VH(vi: View) : RecyclerView.ViewHolder(vi) {
        val n: TextView  = vi.findViewById(R.id.txtWifiNombre)
        val e: TextView  = vi.findViewById(R.id.txtWifiEstado)
        val i: ImageView = vi.findViewById(R.id.imgWifiSenal)

        init {
            itemView.setOnClickListener {
                // FIX-ONCLICK-TYPED: reverted to adapterPosition for compatibility.
                @Suppress("DEPRECATION")
                val pos = adapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnClickListener
                val red = redes.getOrNull(pos) ?: return@setOnClickListener
                onClick(red)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_wifi_red, parent, false))

    override fun getItemCount(): Int = redes.size

    private var palette: SettingsPalette? = null

    fun refreshTheme(theme: String) {
        val updated = SettingsPalettePolicy.forTheme(theme)
        if (palette == updated) return
        palette = updated
        notifyItemRangeChanged(0, itemCount)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val red = redes[position]
        holder.n.text = red.SSID
        holder.e.visibility = if (red === connected) View.VISIBLE else View.GONE

        val palette = palette

        if (palette != null) {
            holder.n.setTextColor(palette.textPrimary)
            holder.i.imageTintList = ColorStateList.valueOf(palette.textSecondary)
            holder.e.setTextColor(palette.textPrimary)
        } else {
            holder.n.setTextColor(Color.WHITE)
            holder.i.imageTintList = ColorStateList.valueOf(0xAAFFFFFF.toInt())
            holder.e.setTextColor(0xFF4CAF50.toInt())
        }

        val nivel = WifiManager.calculateSignalLevel(red.level, 5)
        val icono = when (nivel) {
            0, 1 -> R.drawable.ic_wifi_1_bar
            2    -> R.drawable.ic_wifi_2_bar
            3    -> R.drawable.ic_wifi_3_bar
            4    -> R.drawable.ic_wifi_4_bar
            else -> R.drawable.ic_wifi
        }
        holder.i.setImageResource(icono)
        holder.itemView.contentDescription = buildString {
            append(red.SSID)
            append(", señal ").append(nivel).append(" de 4")
            if (red === connected) append(", conectada")
        }
    }

    fun actualizar(nuevasRedes: List<ScanResult>, nuevaSsid: String?, nuevaBssid: String? = null) {
        val anteriores = redes
        val nextConnected = nuevasRedes.connectedNetwork(nuevaSsid, nuevaBssid)

        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize(): Int = anteriores.size
            override fun getNewListSize(): Int = nuevasRedes.size

            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val old = anteriores[oldItemPosition]
                val new = nuevasRedes[newItemPosition]
                return old.SSID == new.SSID && old.BSSID == new.BSSID
            }

            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                val old = anteriores[oldItemPosition]
                val new = nuevasRedes[newItemPosition]
                return old.level == new.level && (old === connected) == (new === nextConnected)
            }
        })

        redes = nuevasRedes
        connected = nextConnected
        diff.dispatchUpdatesTo(this)
    }
}

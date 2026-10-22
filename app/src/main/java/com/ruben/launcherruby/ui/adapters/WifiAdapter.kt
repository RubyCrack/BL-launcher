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
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.settings.SettingsPalettePolicy

/** Displays nearby access points; DiffUtil owns their SSID/BSSID identity. */
@Suppress("DEPRECATION")
internal class WifiAdapter(
    private val redes: MutableList<ScanResult>,
    private var ssidConectado: String,
    // FIX-ONCLICK-TYPED: callback recibe la red seleccionada.
    private val onClick: (ScanResult) -> Unit
) : RecyclerView.Adapter<WifiAdapter.VH>() {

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

    // FIX-PERFORMANCE: Cache the palette to avoid disk I/O in onBindViewHolder.
    // Theme changes trigger activity.recreate(), so this cache remains valid for the adapter's lifecycle.
    private var cachedPalette: com.ruben.launcherruby.ui.settings.SettingsPalette? = null
    private var isPaletteCached = false

    override fun onBindViewHolder(holder: VH, position: Int) {
        val red = redes[position]
        holder.n.text = red.SSID
        holder.e.visibility = if (red.SSID == ssidConectado) View.VISIBLE else View.GONE

        if (!isPaletteCached) {
            val theme = ProfilePrefsManager(holder.itemView.context).getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME)
            cachedPalette = SettingsPalettePolicy.forTheme(theme)
            isPaletteCached = true
        }
        val palette = cachedPalette

        if (palette != null) {
            holder.n.setTextColor(palette.textPrimary)
            holder.i.imageTintList = ColorStateList.valueOf(palette.textSecondary)
            holder.e.setTextColor(0xFF176B35.toInt())
        } else {
            holder.n.setTextColor(Color.WHITE)
            holder.i.imageTintList = ColorStateList.valueOf(0xAAFFFFFF.toInt())
            holder.e.setTextColor(0xFF4CAF50.toInt())
        }

        val nivel = WifiManager.calculateSignalLevel(red.level, 5)
        val icono = when (nivel) {
            1    -> R.drawable.ic_wifi_1_bar
            2    -> R.drawable.ic_wifi_2_bar
            3    -> R.drawable.ic_wifi_3_bar
            4    -> R.drawable.ic_wifi_4_bar
            else -> R.drawable.ic_wifi
        }
        holder.i.setImageResource(icono)
    }

    fun actualizar(nuevasRedes: List<ScanResult>, nuevaSsid: String) {
        val anteriores   = redes.toList()
        val ssidAnterior = ssidConectado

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
                val oldConnected = old.SSID == ssidAnterior
                val newConnected = new.SSID == nuevaSsid
                return old.SSID == new.SSID &&
                        old.BSSID == new.BSSID &&
                        old.level == new.level &&
                        oldConnected == newConnected
            }
        })

        redes.clear()
        redes.addAll(nuevasRedes)
        ssidConectado = nuevaSsid
        diff.dispatchUpdatesTo(this)
    }
}

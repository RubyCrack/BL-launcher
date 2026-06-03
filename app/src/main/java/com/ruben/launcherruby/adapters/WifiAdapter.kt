package com.ruben.launcherruby.adapters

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

@Suppress("DEPRECATION")
internal class WifiAdapter(
    private val redes: MutableList<ScanResult>,
    private var ssidConectado: String,
    private val onClick: () -> Unit
) : RecyclerView.Adapter<WifiAdapter.VH>() {

    init {
        setHasStableIds(true)
    }

    inner class VH(vi: View) : RecyclerView.ViewHolder(vi) {
        val n: TextView = vi.findViewById(R.id.txtWifiNombre)
        val e: TextView = vi.findViewById(R.id.txtWifiEstado)
        val i: ImageView = vi.findViewById(R.id.imgWifiSenal)

        init {
            itemView.setOnClickListener { onClick() }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_wifi_red, parent, false))

    override fun getItemCount(): Int = redes.size

    override fun getItemId(position: Int): Long =
        "${redes[position].SSID}|${redes[position].BSSID}".hashCode().toLong()

    override fun onBindViewHolder(holder: VH, position: Int) {
        val red = redes[position]
        holder.n.text = red.SSID
        holder.e.visibility = if (red.SSID == ssidConectado) View.VISIBLE else View.GONE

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
        val anteriores = redes.toList()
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

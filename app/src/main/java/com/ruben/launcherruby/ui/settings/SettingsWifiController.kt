package com.ruben.launcherruby.ui.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.net.wifi.ScanResult
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ruben.launcherruby.ui.adapters.WifiAdapter
import com.ruben.launcherruby.databinding.TabConnectionsWifiBinding
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager

class SettingsWifiController(
    private val activity: AppCompatActivity,
    private val updateButtonState: (android.widget.TextView?, Boolean) -> Unit
) {
    private var wifiThread: HandlerThread? = null
    private var wifiHandler: Handler? = null
    private val uiHandler = Handler(Looper.getMainLooper())
    private var wifiScanReceiver: BroadcastReceiver? = null
    private var wifiAdapter: WifiAdapter? = null
    private val updateGate = SettingsWifiUpdateGate()
    private data class WifiSnapshot(val enabled: Boolean, val networks: List<ScanResult>, val connectedSsid: String)

    @Suppress("DEPRECATION")
    fun bind(binding: TabConnectionsWifiBinding) {
        pauseSection()
        ensureThread()
        val generation = updateGate.activate()

        val wifiManager = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val recyclerView = binding.listaRedes
        val emptyView = binding.txtSinRedes
        recyclerView.layoutManager = LinearLayoutManager(activity)

        fun updateWifiButtons(enabled: Boolean?) {
            updateButtonState(binding.btnWifiOn, enabled == true)
            updateButtonState(binding.btnWifiOff, enabled == false)
        }

        fun refresh(scan: Boolean = false, power: Boolean? = null) {
            if (!updateGate.isActive(generation)) return
            updateNetworks(wifiManager, recyclerView, emptyView, generation, ::updateWifiButtons, scan, power)
        }
        updateWifiButtons(null)
        binding.btnWifiOn.setOnClickListener { refresh(scan = true, power = true) }
        binding.btnWifiOff.setOnClickListener { refresh(power = false) }

        wifiScanReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (activity.isDestroyed || activity.isFinishing) return
                if (intent?.action == WifiManager.WIFI_STATE_CHANGED_ACTION) {
                    refresh(scan = true)
                } else if (intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) == true) {
                    refresh()
                }
            }
        }
        ContextCompat.registerReceiver(
            activity,
            wifiScanReceiver,
            IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION).apply { addAction(WifiManager.WIFI_STATE_CHANGED_ACTION) },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        refresh(scan = true)
    }

    fun pauseSection() {
        updateGate.clear()
        uiHandler.removeCallbacksAndMessages(null)
        unregisterReceiver()
        wifiHandler?.removeCallbacksAndMessages(null)
        wifiAdapter = null
    }

    fun refreshTheme() {
        wifiAdapter?.refreshTheme(ProfilePrefsManager(activity).getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME))
    }

    fun destroy() {
        pauseSection()
        try {
            wifiThread?.let {
                if (it.isAlive) {
                    it.quitSafely()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("Settings", "Error destroy thread: ${e.message}")
        }
        wifiThread = null
        wifiHandler = null
        wifiAdapter = null
    }

    private fun ensureThread() {
        if (wifiThread == null) {
            val thread = HandlerThread(WIFI_THREAD_NAME).apply { start() }
            wifiThread = thread
            wifiHandler = Handler(thread.looper)
        }
    }

    @Suppress("DEPRECATION")
    private fun updateNetworks(
        wifiManager: WifiManager,
        recyclerView: RecyclerView,
        emptyView: View,
        generation: Long,
        updateWifiButtons: (Boolean?) -> Unit,
        scan: Boolean,
        power: Boolean?
    ) {
        val worker = wifiHandler ?: return
        if (wifiThread?.isAlive != true) return
        worker.post sample@{
            if (!updateGate.isActive(generation)) return@sample
            val accepted = power?.let {
                runCatching { wifiManager.setWifiEnabled(it) }.getOrDefault(false)
            } ?: true
            val snapshot = runCatching {
                val enabled = wifiManager.isWifiEnabled
                WifiSnapshot(enabled,
                    if (enabled) getScanResults(wifiManager) else emptyList(),
                    if (enabled) getConnectedSsid(wifiManager) else "")
            }.getOrNull()
            if (scan && snapshot?.enabled == true && updateGate.isActive(generation)) {
                runCatching { wifiManager.startScan() }
            }

            uiHandler.post publish@{
                if (!updateGate.isActive(generation)) return@publish
                if (activity.isDestroyed || activity.isFinishing) return@publish
                if (!recyclerView.isAttachedToWindow) return@publish
                updateWifiButtons(snapshot?.enabled)
                if (!accepted) {
                    com.ruben.launcherruby.ui.common.AlertUtils.show(activity, "No se pudo cambiar el estado del Wi-Fi")
                }
                if (showEmptyState(snapshot?.networks.orEmpty(), recyclerView, emptyView)) return@publish
                updateAdapter(requireNotNull(snapshot).networks, snapshot.connectedSsid, recyclerView, emptyView)
            }
        }
    }

    private fun getScanResults(wifiManager: WifiManager): List<android.net.wifi.ScanResult> =
        try {
            wifiManager.scanResults?.toList() ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }

    @Suppress("DEPRECATION")
    private fun getConnectedSsid(wifiManager: WifiManager): String =
        wifiManager.connectionInfo?.ssid?.replace("\"", "") ?: ""

    private fun showEmptyState(
        networks: List<android.net.wifi.ScanResult>,
        recyclerView: RecyclerView,
        emptyView: View
    ): Boolean {
        val empty = networks.isEmpty()
        recyclerView.visibility = if (empty) View.GONE else View.VISIBLE
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        return empty
    }

    private fun updateAdapter(
        networks: List<android.net.wifi.ScanResult>,
        connectedSsid: String,
        recyclerView: RecyclerView,
        emptyView: View
    ) {
        emptyView.visibility = View.GONE
        val adapter = wifiAdapter
        if (adapter == null || recyclerView.adapter !== adapter) {
            wifiAdapter = WifiAdapter(networks.toMutableList(), connectedSsid) {
                activity.startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
            }
            refreshTheme()
            recyclerView.adapter = wifiAdapter
        } else {
            adapter.actualizar(networks, connectedSsid)
        }
    }

    private fun unregisterReceiver() {
        wifiScanReceiver?.let {
            try {
                activity.unregisterReceiver(it)
            } catch (e: Exception) {
                android.util.Log.e("Settings", "Receiver fail: ${e.message}")
            }
        }
        wifiScanReceiver = null
    }

    private companion object {
        private const val WIFI_THREAD_NAME = "wifi-th"
    }
}

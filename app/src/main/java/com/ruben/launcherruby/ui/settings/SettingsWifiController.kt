package com.ruben.launcherruby.ui.settings

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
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
    private var sessionGeneration: Long? = null

    @Suppress("DEPRECATION")
    fun bind(binding: TabConnectionsWifiBinding) {
        ensureThread()
        sessionGeneration = updateGate.activate()

        val wifiManager = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val recyclerView = binding.listaRedes
        val emptyView = binding.txtSinRedes
        recyclerView.layoutManager = LinearLayoutManager(activity)

        fun updateWifiButtons(enabled: Boolean) {
            updateButtonState(binding.btnWifiOn, enabled)
            updateButtonState(binding.btnWifiOff, !enabled)
        }

        fun refreshPowerState() {
            val enabled = wifiManager.isWifiEnabled
            updateWifiButtons(enabled)
            if (!enabled) showEmptyState(emptyList(), recyclerView, emptyView)
        }
        fun changePowerState(enabled: Boolean) {
            val accepted = runCatching { wifiManager.setWifiEnabled(enabled) }.getOrDefault(false)
            // setWifiEnabled is asynchronous and may be rejected; never present the request as success.
            refreshPowerState()
            if (!accepted) com.ruben.launcherruby.ui.common.AlertUtils.show(activity, "No se pudo cambiar el estado del Wi-Fi")
        }
        refreshPowerState()
        binding.btnWifiOn.setOnClickListener { changePowerState(true) }
        binding.btnWifiOff.setOnClickListener { changePowerState(false) }

        unregisterReceiver()
        wifiScanReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (activity.isDestroyed || activity.isFinishing) return
                if (intent?.action == WifiManager.WIFI_STATE_CHANGED_ACTION) {
                    sessionGeneration = updateGate.activate()
                    refreshPowerState()
                    if (wifiManager.isWifiEnabled) {
                        updateNetworks(wifiManager, recyclerView, emptyView)
                        wifiManager.startScan()
                    }
                } else if (intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) == true) {
                    updateNetworks(wifiManager, recyclerView, emptyView)
                }
            }
        }
        ContextCompat.registerReceiver(
            activity,
            wifiScanReceiver,
            IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION).apply { addAction(WifiManager.WIFI_STATE_CHANGED_ACTION) },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        if (wifiManager.isWifiEnabled) {
            updateNetworks(wifiManager, recyclerView, emptyView)
            wifiManager.startScan()
        }
    }

    fun pauseSection() {
        updateGate.clear()
        sessionGeneration = null
        uiHandler.removeCallbacksAndMessages(null)
        unregisterReceiver()
        wifiHandler?.removeCallbacksAndMessages(null)
        wifiAdapter = null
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
    private fun updateNetworks(wifiManager: WifiManager, recyclerView: RecyclerView, emptyView: View) {
        val worker = wifiHandler ?: return
        if (wifiThread?.isAlive != true) return
        val generation = sessionGeneration ?: return
        worker.post {
            val networks = getScanResults(wifiManager)
            val connectedSsid = getConnectedSsid(wifiManager)

            uiHandler.post {
                if (!updateGate.isActive(generation)) return@post
                if (activity.isDestroyed) return@post
                if (!recyclerView.isAttachedToWindow) return@post
                if (!wifiManager.isWifiEnabled) {
                    showEmptyState(emptyList(), recyclerView, emptyView)
                    return@post
                }
                if (showEmptyState(networks, recyclerView, emptyView)) return@post
                updateAdapter(networks, connectedSsid, recyclerView, emptyView)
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

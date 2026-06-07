package com.ruben.launcherruby.ui.settings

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

    init {
        activity.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) {
                destroy()
            }
        })
    }

    @Suppress("DEPRECATION")
    fun bind(binding: TabConnectionsWifiBinding) {
        ensureThread()

        val wifiManager = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val recyclerView = binding.listaRedes
        val emptyView = binding.txtSinRedes
        recyclerView.layoutManager = LinearLayoutManager(activity)

        fun updateWifiButtons(enabled: Boolean) {
            updateButtonState(binding.btnWifiOn, enabled)
            updateButtonState(binding.btnWifiOff, !enabled)
        }

        updateWifiButtons(wifiManager.isWifiEnabled)
        binding.btnWifiOn.setOnClickListener {
            wifiManager.isWifiEnabled = true
            updateWifiButtons(true)
            wifiManager.startScan()
        }
        binding.btnWifiOff.setOnClickListener {
            wifiManager.isWifiEnabled = false
            updateWifiButtons(false)
        }

        unregisterReceiver()
        wifiScanReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (activity.isDestroyed || activity.isFinishing) return
                if (intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) == true) {
                    updateNetworks(wifiManager, recyclerView, emptyView)
                }
            }
        }
        ContextCompat.registerReceiver(
            activity,
            wifiScanReceiver,
            IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        if (wifiManager.isWifiEnabled) {
            updateNetworks(wifiManager, recyclerView, emptyView)
            wifiManager.startScan()
        }
    }

    fun clearSection() {
        unregisterReceiver()
        wifiHandler?.removeCallbacksAndMessages(null)
        wifiAdapter = null
    }

    fun destroy() {
        uiHandler.removeCallbacksAndMessages(null)
        unregisterReceiver()
        try {
            wifiThread?.let {
                if (it.isAlive) {
                    wifiHandler?.removeCallbacksAndMessages(null)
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
            wifiThread = HandlerThread(WIFI_THREAD_NAME).apply { start() }
            wifiHandler = Handler(wifiThread!!.looper)
        }
    }

    @Suppress("DEPRECATION")
    private fun updateNetworks(wifiManager: WifiManager, recyclerView: RecyclerView, emptyView: View) {
        val worker = wifiHandler ?: return
        if (wifiThread?.isAlive != true) return
        worker.post {
            val networks = getScanResults(wifiManager)
            val connectedSsid = getConnectedSsid(wifiManager)

            uiHandler.post {
                if (activity.isDestroyed) return@post
                if (!recyclerView.isAttachedToWindow) return@post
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

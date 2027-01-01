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
import android.widget.TextView
import com.ruben.launcherruby.R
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
    private var boundBinding: TabConnectionsWifiBinding? = null
    private val updateGate = SettingsWifiUpdateGate()
    private var scanTimeout: Runnable? = null
    private data class WifiSnapshot(
        val enabled: Boolean,
        val networks: List<ScanResult> = emptyList(),
        val ssid: String? = null,
        val bssid: String? = null
    )

    @Suppress("DEPRECATION")
    fun bind(binding: TabConnectionsWifiBinding) {
        pauseSection()
        if (activity.isDestroyed || activity.isFinishing) return
        ensureThread()
        boundBinding = binding
        val generation = updateGate.activate()

        val wifiManager = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val recyclerView = binding.listaRedes
        val emptyView = binding.txtSinRedes
        recyclerView.layoutManager = LinearLayoutManager(recyclerView.context)
        showEmptyState(emptyList(), recyclerView, emptyView, R.string.settings_wifi_checking)

        fun updateWifiButtons(enabled: Boolean?) {
            updateButtonState(binding.btnWifiOn, enabled == true)
            updateButtonState(binding.btnWifiOff, enabled == false)
        }

        if (wifiManager == null) {
            updateWifiButtons(null)
            showEmptyState(emptyList(), recyclerView, emptyView, R.string.settings_wifi_error)
            binding.btnWifiSettings.setOnClickListener { openWifiSettings() }
            return
        }

        fun refresh(scan: Boolean = false, power: Boolean? = null) {
            if (!updateGate.isActive(generation)) return
            updateNetworks(wifiManager, recyclerView, emptyView, generation, ::updateWifiButtons, scan, power)
        }
        updateWifiButtons(null)
        binding.btnWifiOn.setOnClickListener { refresh(scan = true, power = true) }
        binding.btnWifiOff.setOnClickListener { refresh(power = false) }
        binding.btnWifiSettings.setOnClickListener { openWifiSettings() }

        wifiScanReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (activity.isDestroyed || activity.isFinishing || isInitialStickyBroadcast) return
                when (intent?.action) {
                    WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                        val state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                        if (state == WifiManager.WIFI_STATE_ENABLING || state == WifiManager.WIFI_STATE_DISABLING) return
                        refresh(scan = true)
                    }
                    WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> refresh()
                    WifiManager.NETWORK_STATE_CHANGED_ACTION -> if (recyclerView.visibility == View.VISIBLE) refresh()
                }
            }
        }
        ContextCompat.registerReceiver(
            activity,
            wifiScanReceiver,
            IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION).apply {
                addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
                addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        refresh(scan = true)
    }

    fun pauseSection() {
        updateGate.clear()
        uiHandler.removeCallbacksAndMessages(null)
        scanTimeout = null
        unregisterReceiver()
        wifiHandler?.removeCallbacksAndMessages(null)
        boundBinding?.let {
            it.btnWifiOn.setOnClickListener(null)
            it.btnWifiOff.setOnClickListener(null)
            it.btnWifiSettings.setOnClickListener(null)
            it.listaRedes.adapter = null
        }
        boundBinding = null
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
        if (wifiThread?.isAlive != true) {
            val thread = HandlerThread(WIFI_THREAD_NAME).apply { start() }
            wifiThread = thread
            wifiHandler = Handler(thread.looper)
        }
    }

    @Suppress("DEPRECATION")
    private fun updateNetworks(
        wifiManager: WifiManager,
        recyclerView: RecyclerView,
        emptyView: TextView,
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
            if (!updateGate.isActive(generation)) return@sample
            val missingLocationPermission = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S &&
                androidx.core.content.ContextCompat.checkSelfPermission(
                    activity, android.Manifest.permission.ACCESS_FINE_LOCATION
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
                androidx.core.content.ContextCompat.checkSelfPermission(
                    activity, android.Manifest.permission.ACCESS_COARSE_LOCATION
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            val locationOff = !missingLocationPermission &&
                android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S &&
                runCatching {
                    val manager = activity.getSystemService(android.location.LocationManager::class.java)
                    manager != null && !androidx.core.location.LocationManagerCompat.isLocationEnabled(manager)
                }.getOrDefault(false)
            val result = runCatching {
                val enabled = wifiManager.isWifiEnabled
                if (!updateGate.isActive(generation)) return@sample
                if (!enabled || missingLocationPermission || locationOff) return@runCatching WifiSnapshot(enabled)
                val networks = getScanResults(wifiManager)
                if (!updateGate.isActive(generation)) return@sample
                val connection = wifiManager.connectionInfo
                WifiSnapshot(enabled, networks, connection?.ssid, connection?.bssid)
            }
            val snapshot = result.getOrNull()
            val scanAccepted = if (scan && snapshot?.enabled == true && !missingLocationPermission &&
                !locationOff && updateGate.isActive(generation)
            ) {
                runCatching { wifiManager.startScan() }.getOrDefault(false)
            } else null

            uiHandler.post publish@{
                if (!updateGate.isActive(generation)) return@publish
                if (activity.isDestroyed || activity.isFinishing) return@publish
                if (!recyclerView.isAttachedToWindow) return@publish
                updateWifiButtons(snapshot?.enabled)
                if (!accepted) {
                    com.ruben.launcherruby.ui.common.AlertUtils.show(activity, "No se pudo cambiar el estado del Wi-Fi")
                }
                scanTimeout?.let(uiHandler::removeCallbacks)
                scanTimeout = null
                val emptyText = when {
                    result.exceptionOrNull() is SecurityException -> R.string.settings_wifi_permission
                    snapshot == null -> R.string.settings_wifi_error
                    !snapshot.enabled -> R.string.settings_wifi_disabled
                    missingLocationPermission -> R.string.settings_wifi_permission
                    locationOff -> R.string.settings_wifi_location_off
                    scanAccepted == true -> R.string.settings_wifi_searching
                    scanAccepted == false -> R.string.settings_wifi_scan_rejected
                    else -> R.string.settings_wifi_empty
                }
                if (showEmptyState(snapshot?.networks.orEmpty(), recyclerView, emptyView, emptyText)) {
                    if (scanAccepted == true) {
                        scanTimeout = Runnable {
                            updateNetworks(wifiManager, recyclerView, emptyView, generation, updateWifiButtons, false, null)
                        }.also { uiHandler.postDelayed(it, SCAN_WAIT_MS) }
                    }
                    return@publish
                }
                updateAdapter(requireNotNull(snapshot).networks, snapshot.ssid, snapshot.bssid, recyclerView)
            }
        }
    }

    private fun getScanResults(wifiManager: WifiManager): List<ScanResult> =
        wifiManager.scanResults?.filter { !it.SSID.isNullOrBlank() } ?: emptyList()

    private fun showEmptyState(
        networks: List<android.net.wifi.ScanResult>,
        recyclerView: RecyclerView,
        emptyView: TextView,
        emptyText: Int
    ): Boolean {
        val empty = networks.isEmpty()
        recyclerView.visibility = if (empty) View.GONE else View.VISIBLE
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) emptyView.setText(emptyText)
        return empty
    }

    private fun updateAdapter(
        networks: List<android.net.wifi.ScanResult>,
        connectedSsid: String?,
        connectedBssid: String?,
        recyclerView: RecyclerView
    ) {
        val adapter = wifiAdapter
        if (adapter == null || recyclerView.adapter !== adapter) {
            wifiAdapter = WifiAdapter(networks, connectedSsid, connectedBssid) {
                openWifiSettings()
            }
            refreshTheme()
            recyclerView.adapter = wifiAdapter
        } else {
            adapter.actualizar(networks, connectedSsid, connectedBssid)
        }
    }

    private fun openWifiSettings() {
        val routes = listOf(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS), Intent(android.provider.Settings.ACTION_SETTINGS))
        if (SettingsUsageAccessRoutePolicy.launch(routes, activity::startActivity) == null) {
            com.ruben.launcherruby.ui.common.AlertUtils.show(activity, activity.getString(R.string.settings_permission_screen_unavailable))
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
        private const val SCAN_WAIT_MS = 10_000L
    }
}

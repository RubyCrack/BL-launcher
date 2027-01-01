package com.ruben.launcherruby.ui.home.dashboard

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.toColorInt
import kotlinx.coroutines.CoroutineScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.ui.home.map.HomeGpsStatus
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionResolver
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeClassicConnectivityController(
    context: Context,
    private val lifecycleScope: CoroutineScope,
    bluetoothViews: RowViews,
    wifiViews: RowViews,
    gpsViews: RowViews,
    private val sampleConnections: (() -> Pair<ClassicConnectionRow, ClassicConnectionRow>)? = null
) {
    data class RowViews(
        val icon: ImageView,
        val title: TextView,
        val detail: TextView
    )

    private val appContext = context.applicationContext
    private var bluetoothViews: RowViews? = bluetoothViews
    private var wifiViews: RowViews? = wifiViews
    private var gpsViews: RowViews? = gpsViews
    private val samplingGate = ClassicConnectivitySamplingGate(::launchFullRefresh)
    private var lastRenderedState: ClassicConnectivityState? = null
    private var lastGpsRow: ClassicConnectionRow? = null
    private var periodicJob: Job? = null
    private var gpsStatus = HomeGpsStatus.INACTIVE
    private var gnssSignal = GnssSignalSnapshot()

    fun start() {
        if (gpsViews == null || !samplingGate.start()) return
        renderGpsRow()
        periodicJob = lifecycleScope.launch {
            while (isActive) {
                delay(CLASSIC_CONNECTIVITY_REFRESH_INTERVAL_MS)
                samplingGate.onCadence()
            }
        }
    }

    fun onGnssSignal(snapshot: GnssSignalSnapshot) {
        gnssSignal = snapshot
        renderGpsRow()
    }

    fun onGpsStatus(status: HomeGpsStatus) {
        gpsStatus = status
        renderGpsRow()
    }

    private fun launchFullRefresh(request: ClassicConnectivitySampleRequest) {
        lifecycleScope.launch {
            try {
                val (bluetooth, wifi) = withContext(DispatcherProvider.telemetry) {
                    sampleConnections?.invoke() ?: (sampleBluetoothRow() to sampleWifiRow())
                }
                if (samplingGate.accepts(request)) {
                    // Freshness can change while Binder is blocked; GPS is projected at publication.
                    render(ClassicConnectivityState(bluetooth, wifi, currentGpsRow()))
                }
            } finally {
                samplingGate.complete(request)
            }
        }
    }

    fun stop() {
        if (!samplingGate.stop()) return
        periodicJob?.cancel()
        periodicJob = null
        // A synchronous Binder read must finish before another sample can start.
    }

    fun release() {
        bluetoothViews = null
        wifiViews = null
        gpsViews = null
        stop()
    }

    private fun sampleBluetoothRow(): ClassicConnectionRow = ClassicConnectivityRowPolicy.bluetooth(
        BluetoothConnectionResolver.sample(appContext),
        JancarBluetoothClient.snapshot.value.connDeviceName
    )

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun sampleWifiRow(): ClassicConnectionRow =
        ClassicConnectivityRowPolicy.sampleOrNeutral(WIFI_TITLE) {
            val manager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return@sampleOrNeutral ClassicConnectivityRowPolicy.neutral(WIFI_TITLE)
            if (!manager.isWifiEnabled) {
                return@sampleOrNeutral ClassicConnectionRow(
                    WIFI_TITLE,
                    OFF_DETAIL,
                    ClassicSignalLevel.NONE
                )
            }

            val connection = manager.connectionInfo
            val connected = (connection != null && connection.networkId != -1) ||
                isWifiActiveNetworkConnected()
            val ssid = connection?.ssid.toDisplaySsid().takeIf { connected }
            val rssi = connection?.rssi
                ?.takeIf { connected && it in MIN_VALID_RSSI..MAX_VALID_RSSI }
            val level = ClassicConnectivityState.wifiLevel(rssi)
            val detail = when {
                ssid != null -> "$ssid$DETAIL_SEPARATOR${signalLabel(level)}"
                connected -> "$CONNECTED_DETAIL$DETAIL_SEPARATOR${signalLabel(level)}"
                else -> AVAILABLE_DETAIL
            }
            ClassicConnectionRow(
                title = WIFI_TITLE,
                detail = detail,
                level = level
            )
        }

    @Suppress("DEPRECATION")
    private fun isWifiActiveNetworkConnected(): Boolean = runCatching {
        val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        connectivity?.activeNetworkInfo?.let {
            it.isConnected && it.type == ConnectivityManager.TYPE_WIFI
        } == true
    }.getOrDefault(false)

    private fun currentGpsRow(): ClassicConnectionRow = ClassicConnectivityState.gpsRow(
        gpsStatus, gnssSignal, LauncherEventBus.health.value.lastGpsAccuracyM
    )

    private fun renderGpsRow() {
        val row = currentGpsRow()
        if (lastGpsRow == row) return
        renderRow(gpsViews, row, R.drawable.ic_location)
        lastGpsRow = row
    }

    private fun render(state: ClassicConnectivityState) {
        val changedRows = ClassicConnectivityRenderPolicy.changedRows(lastRenderedState, state, lastGpsRow)
        if (changedRows.bluetooth) {
            renderRow(bluetoothViews, state.bluetooth, R.drawable.ic_bluetooth)
        }
        if (changedRows.wifi) {
            renderRow(wifiViews, state.wifi, wifiIcon(state.wifi.level))
        }
        if (changedRows.gps) {
            renderRow(gpsViews, state.gps, R.drawable.ic_location)
            lastGpsRow = state.gps
        }
        lastRenderedState = state
    }

    private fun renderRow(views: RowViews?, row: ClassicConnectionRow, iconRes: Int) {
        if (views == null) return
        views.title.text = row.title
        views.detail.text = row.detail
        views.icon.setImageResource(iconRes)
        views.icon.imageTintList = ColorStateList.valueOf(signalColor(row.level))
    }

    private fun wifiIcon(level: ClassicSignalLevel): Int = when (level) {
        ClassicSignalLevel.NONE -> R.drawable.ic_no_wifi_3_bar
        ClassicSignalLevel.WEAK -> R.drawable.ic_wifi_1_bar
        ClassicSignalLevel.GOOD -> R.drawable.ic_wifi_3_bar
        ClassicSignalLevel.EXCELLENT -> R.drawable.ic_wifi_4_bar
    }

    private fun signalColor(level: ClassicSignalLevel): Int = when (level) {
        ClassicSignalLevel.NONE -> SIGNAL_NONE_COLOR
        ClassicSignalLevel.WEAK -> SIGNAL_WEAK_COLOR
        ClassicSignalLevel.GOOD -> SIGNAL_GOOD_COLOR
        ClassicSignalLevel.EXCELLENT -> SIGNAL_EXCELLENT_COLOR
    }

    private fun signalLabel(level: ClassicSignalLevel): String = when (level) {
        ClassicSignalLevel.NONE -> ClassicConnectivityRowPolicy.NEUTRAL_DETAIL
        ClassicSignalLevel.WEAK -> "Debil"
        ClassicSignalLevel.GOOD -> "Buena"
        ClassicSignalLevel.EXCELLENT -> "Excelente"
    }

    private fun String?.toDisplaySsid(): String? = this
        ?.trim()
        ?.removeSurrounding("\"")
        ?.takeIf { it.isNotBlank() && !it.equals(WifiManager.UNKNOWN_SSID, ignoreCase = true) }

    private companion object {
        const val MIN_VALID_RSSI = -126
        const val MAX_VALID_RSSI = 0
        const val WIFI_TITLE = "Wi-Fi"
        const val OFF_DETAIL = "Apagado"
        const val AVAILABLE_DETAIL = "Disponible"
        const val CONNECTED_DETAIL = "Conectado"
        const val DETAIL_SEPARATOR = " | "
        val SIGNAL_NONE_COLOR = "#6F7882".toColorInt()
        val SIGNAL_WEAK_COLOR = "#FFB020".toColorInt()
        val SIGNAL_GOOD_COLOR = "#4DA3D9".toColorInt()
        val SIGNAL_EXCELLENT_COLOR = "#55C878".toColorInt()
    }
}

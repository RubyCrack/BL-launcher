package com.ruben.launcherruby.ui.home.dashboard

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.res.ColorStateList
import android.net.wifi.WifiManager
import android.widget.ImageView
import android.widget.TextView
import androidx.core.graphics.toColorInt
import androidx.lifecycle.LifecycleCoroutineScope
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class HomeClassicConnectivityController(
    context: Context,
    private val lifecycleScope: LifecycleCoroutineScope,
    private val bluetoothViews: RowViews,
    private val wifiViews: RowViews,
    private val gpsViews: RowViews
) {
    data class RowViews(
        val icon: ImageView,
        val title: TextView,
        val detail: TextView
    )

    private val appContext = context.applicationContext
    private val samplingGate = ClassicConnectivitySamplingGate(::launchFullRefresh)
    private var lastRenderedState: ClassicConnectivityState? = null
    private var periodicJob: Job? = null

    fun start() {
        if (!samplingGate.start()) return
        periodicJob = lifecycleScope.launch {
            while (isActive) {
                delay(CLASSIC_CONNECTIVITY_REFRESH_INTERVAL_MS)
                samplingGate.onCadence()
            }
        }
    }

    fun onGnssSignal(snapshot: GnssSignalSnapshot) {
        samplingGate.onGnssSignal(snapshot)
    }

    private fun launchFullRefresh(request: ClassicConnectivitySampleRequest) {
        lifecycleScope.launch {
            try {
                val state = withContext(DispatcherProvider.io) {
                    sampleState(request.gnssSignal)
                }
                if (samplingGate.accepts(request)) render(state)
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

    @SuppressLint("MissingPermission")
    private fun sampleState(gnssSignal: GnssSignalSnapshot): ClassicConnectivityState =
        ClassicConnectivityState(
            bluetooth = sampleBluetoothRow(),
            wifi = sampleWifiRow(),
            gps = sampleGpsRow(gnssSignal)
        )

    @SuppressLint("MissingPermission")
    private fun sampleBluetoothRow(): ClassicConnectionRow {
        val nativeSnapshot = JancarBluetoothClient.snapshot.value
        return ClassicConnectivityRowPolicy.sampleBluetooth(
            nativeSnapshot.a2dpConnected,
            nativeSnapshot.connDeviceName
        ) {
            val adapter = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
                ?.adapter
                ?: return@sampleBluetooth ClassicConnectivityRowPolicy.neutral(BLUETOOTH_TITLE)
            if (!adapter.isEnabled) {
                return@sampleBluetooth ClassicConnectionRow(
                    BLUETOOTH_TITLE,
                    OFF_DETAIL,
                    ClassicSignalLevel.NONE
                )
            }

            val connected = adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothAdapter.STATE_CONNECTED ||
                adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothAdapter.STATE_CONNECTED
            val detail = if (connected) {
                nativeSnapshot.connDeviceName.trim().ifBlank { CONNECTED_DETAIL }
            } else {
                AVAILABLE_DETAIL
            }
            ClassicConnectionRow(
                title = BLUETOOTH_TITLE,
                detail = detail,
                level = if (connected) ClassicSignalLevel.GOOD else ClassicSignalLevel.NONE
            )
        }
    }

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
            val connected = connection != null && connection.networkId != -1
            val ssid = connection?.ssid.toDisplaySsid().takeIf { connected }
            if (connected && ssid == null) {
                return@sampleOrNeutral ClassicConnectivityRowPolicy.neutral(WIFI_TITLE)
            }
            val rssi = connection?.rssi
                ?.takeIf { connected && ssid != null && it in MIN_VALID_RSSI..MAX_VALID_RSSI }
            val level = ClassicConnectivityState.wifiLevel(rssi)
            ClassicConnectionRow(
                title = WIFI_TITLE,
                detail = ssid?.let { "$it$DETAIL_SEPARATOR${signalLabel(level)}" } ?: AVAILABLE_DETAIL,
                level = level
            )
        }

    private fun sampleGpsRow(gnssSignal: GnssSignalSnapshot): ClassicConnectionRow =
        ClassicConnectivityRowPolicy.sampleOrNeutral(GPS_TITLE) {
            val accuracyM = LauncherEventBus.health.value.lastGpsAccuracyM
                ?.takeIf { it.isFinite() && it >= 0f }
            val label = ClassicConnectivityState.gpsLabel(gnssSignal.quality, accuracyM)
            val details = buildList {
                add(label)
                if (gnssSignal.quality.hasFix && gnssSignal.satellitesUsedInFix > 0) {
                    add("${gnssSignal.satellitesUsedInFix} sat")
                }
                if (gnssSignal.quality.hasFix && accuracyM != null) {
                    add("${accuracyM.toInt()} m")
                }
            }
            ClassicConnectionRow(
                title = GPS_TITLE,
                detail = details.joinToString(DETAIL_SEPARATOR),
                level = gpsLevel(gnssSignal.quality, accuracyM)
            )
        }

    private fun render(state: ClassicConnectivityState) {
        val changedRows = ClassicConnectivityRenderPolicy.changedRows(lastRenderedState, state)
        if (changedRows.bluetooth) {
            renderRow(bluetoothViews, state.bluetooth, R.drawable.ic_bluetooth)
        }
        if (changedRows.wifi) {
            renderRow(wifiViews, state.wifi, wifiIcon(state.wifi.level))
        }
        if (changedRows.gps) {
            renderRow(gpsViews, state.gps, R.drawable.ic_location)
        }
        lastRenderedState = state
    }

    private fun renderRow(views: RowViews, row: ClassicConnectionRow, iconRes: Int) {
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

    private fun gpsLevel(quality: GnssFixQuality?, accuracyM: Float?): ClassicSignalLevel = when (quality) {
        null, GnssFixQuality.SEARCHING -> ClassicSignalLevel.NONE
        GnssFixQuality.WEAK -> ClassicSignalLevel.WEAK
        GnssFixQuality.LOCKED -> if (accuracyM != null && accuracyM <= 10f) {
            ClassicSignalLevel.EXCELLENT
        } else {
            ClassicSignalLevel.GOOD
        }
    }

    private fun String?.toDisplaySsid(): String? = this
        ?.trim()
        ?.removeSurrounding("\"")
        ?.takeIf { it.isNotBlank() && !it.equals(WifiManager.UNKNOWN_SSID, ignoreCase = true) }

    private val GnssFixQuality?.hasFix: Boolean
        get() = this == GnssFixQuality.WEAK || this == GnssFixQuality.LOCKED

    private companion object {
        const val MIN_VALID_RSSI = -126
        const val MAX_VALID_RSSI = 0
        const val BLUETOOTH_TITLE = "Bluetooth"
        const val WIFI_TITLE = "Wi-Fi"
        const val GPS_TITLE = "GPS"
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

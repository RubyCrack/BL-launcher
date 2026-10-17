package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionState

internal const val CLASSIC_CONNECTIVITY_REFRESH_INTERVAL_MS = 3_000L

internal data class ClassicConnectivitySampleRequest(
    val generation: Long,
    val gnssSignal: GnssSignalSnapshot
)

internal class ClassicConnectivitySamplingGate(
    private val onFullSampleRequested: (ClassicConnectivitySampleRequest) -> Unit
) {
    private var generation = 0L
    private var started = false
    private var latestGnssSignal = GnssSignalSnapshot()
    private var inFlight: ClassicConnectivitySampleRequest? = null
    private var refreshPending = false

    fun start(): Boolean {
        if (started) return false
        generation++
        started = true
        dispatchFullSample()
        return true
    }

    fun stop(): Boolean {
        if (!started) return false
        started = false
        refreshPending = false
        return true
    }

    fun onGnssSignal(snapshot: GnssSignalSnapshot): Boolean {
        if (snapshot == latestGnssSignal) return false
        latestGnssSignal = snapshot
        return true
    }

    fun onCadence() = dispatchFullSample()

    fun accepts(request: ClassicConnectivitySampleRequest): Boolean =
        started && request.generation == generation

    fun complete(request: ClassicConnectivitySampleRequest) {
        if (inFlight !== request) return
        inFlight = null
        if (refreshPending) {
            refreshPending = false
            dispatchFullSample()
        }
    }

    private fun dispatchFullSample() {
        if (!started) return
        if (inFlight != null) {
            refreshPending = true
            return
        }
        val request = ClassicConnectivitySampleRequest(generation, latestGnssSignal)
        inFlight = request
        onFullSampleRequested(request)
    }
}

internal object ClassicConnectivityRowPolicy {
    const val NEUTRAL_DETAIL = "No disponible"

    fun bluetooth(state: BluetoothConnectionState, deviceName: String): ClassicConnectionRow =
        ClassicConnectionRow(
            "Bluetooth",
            when (state) {
                BluetoothConnectionState.CONNECTED -> deviceName.trim().ifBlank { "Conectado" }
                BluetoothConnectionState.OFF -> "Apagado"
                BluetoothConnectionState.AVAILABLE -> "Disponible"
                BluetoothConnectionState.UNKNOWN -> NEUTRAL_DETAIL
            },
            if (state == BluetoothConnectionState.CONNECTED) ClassicSignalLevel.GOOD else ClassicSignalLevel.NONE
        )

    fun neutral(title: String) =
        ClassicConnectionRow(title, NEUTRAL_DETAIL, ClassicSignalLevel.NONE)

    fun sampleOrNeutral(
        title: String,
        sample: () -> ClassicConnectionRow
    ): ClassicConnectionRow = try {
        sample()
    } catch (_: Exception) {
        neutral(title)
    }
}

internal data class ClassicConnectivityRowChanges(
    val bluetooth: Boolean,
    val wifi: Boolean,
    val gps: Boolean
)

internal object ClassicConnectivityRenderPolicy {
    fun changedRows(
        previous: ClassicConnectivityState?,
        current: ClassicConnectivityState
    ) = ClassicConnectivityRowChanges(
        bluetooth = previous?.bluetooth != current.bluetooth,
        wifi = previous?.wifi != current.wifi,
        gps = previous?.gps != current.gps
    )
}

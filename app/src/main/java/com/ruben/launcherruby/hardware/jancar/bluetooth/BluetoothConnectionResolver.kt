package com.ruben.launcherruby.hardware.jancar.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context

internal enum class BluetoothConnectionState { UNKNOWN, OFF, AVAILABLE, CONNECTED }

internal object BluetoothConnectionResolver {
    @SuppressLint("MissingPermission")
    fun sample(context: Context): BluetoothConnectionState =
        resolve(JancarBluetoothClient.snapshot.value.a2dpConnected) {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            when {
                adapter == null -> BluetoothConnectionState.UNKNOWN
                !adapter.isEnabled -> BluetoothConnectionState.OFF
                adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothAdapter.STATE_CONNECTED ||
                    adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothAdapter.STATE_CONNECTED ->
                    BluetoothConnectionState.CONNECTED
                else -> BluetoothConnectionState.AVAILABLE
            }
        }

    fun resolve(oemConnected: Boolean?, sampleAndroid: () -> BluetoothConnectionState): BluetoothConnectionState =
        if (oemConnected == true) BluetoothConnectionState.CONNECTED else try {
            sampleAndroid()
        } catch (_: Exception) {
            BluetoothConnectionState.UNKNOWN
        }
}

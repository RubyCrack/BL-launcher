package com.ruben.launcherruby.hardware.obd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.core.events.DispatcherProvider
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeoutOrNull

internal data class ObdDevice(val address: String, val name: String?, val rssi: Int?, val bonded: Boolean) {
    // A discovery hint, never evidence that the adapter or the ECU has responded.
    val isObdCandidate: Boolean
        get() = name?.let { candidate -> OBD_NAME_PATTERNS.any { it.containsMatchIn(candidate) } } == true

    private companion object {
        val OBD_NAME_PATTERNS = listOf(
            Regex("""(?:^|[^a-z0-9])obd(?:ii|2|link)?(?:$|[^a-z0-9])""", RegexOption.IGNORE_CASE),
            Regex("""(?:^|[^a-z0-9])elm[ _-]?327(?:$|[^a-z0-9])""", RegexOption.IGNORE_CASE),
            Regex("""(?:^|[^a-z0-9])vgate(?:$|[^a-z0-9])""", RegexOption.IGNORE_CASE),
            Regex("""(?:^|[^a-z0-9])vlink(?:er)?(?:$|[^a-z0-9])""", RegexOption.IGNORE_CASE),
            Regex("""(?:^|[^a-z0-9])icar[ _-]?pro(?:[ _-]?2s)?(?:$|[^a-z0-9])""", RegexOption.IGNORE_CASE),
            Regex("""(?:^|[^a-z0-9])veepeak(?:$|[^a-z0-9])""", RegexOption.IGNORE_CASE)
        )
    }
}

@SuppressLint("MissingPermission")
internal class ObdDiscovery(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = DispatcherProvider.io
) {
    private val context = context.applicationContext
    val adapter: BluetoothAdapter?
        get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    suspend fun scan(kind: ObdConnectionKind, onDevice: (ObdDevice) -> Unit) {
        val bluetooth = adapter ?: throw IOException("Bluetooth unavailable")
        withTimeoutOrNull(12_000) {
            val lock = Any()
            val devices = linkedMapOf<String, ObdDevice>()
            val pending = linkedMapOf<String, ObdDevice>()
            callbackFlow {
                fun found(device: BluetoothDevice, rssi: Int?, advertisedName: String? = null) {
                    try {
                        val value = ObdDevice(device.address, advertisedName ?: device.name, rssi, device.bondState == BluetoothDevice.BOND_BONDED)
                        synchronized(lock) {
                            val previous = devices[value.address]
                            if (previous == null && devices.size == MAX_DEVICES) return
                            val latest = value.copy(name = value.name?.takeIf(String::isNotBlank) ?: previous?.name)
                            devices[value.address] = latest
                            pending[value.address] = latest
                        }
                        trySend(Unit)
                    } catch (failure: Exception) { close(failure) }
                }
                if (kind == ObdConnectionKind.BLE) {
                    val scanner = bluetooth.bluetoothLeScanner ?: throw IOException("BLE scanner unavailable")
                    val callback = DetachableBleScanCallback(object : ScanCallback() {
                        override fun onScanResult(callbackType: Int, result: ScanResult) = found(result.device, result.rssi, result.scanRecord?.deviceName)
                        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { found(it.device, it.rssi, it.scanRecord?.deviceName) }
                        override fun onScanFailed(errorCode: Int) { close(IOException("BLE scan error=$errorCode")) }
                    })
                    try {
                        scanner.startScan(callback)
                        awaitClose { }
                    } finally {
                        callback.detach()
                        runCatching { scanner.stopScan(callback) }
                    }
                } else {
                    bluetooth.bondedDevices.filter { it.type != BluetoothDevice.DEVICE_TYPE_LE }.forEach { found(it, null) }
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) {
                            if (intent.action == BluetoothAdapter.ACTION_DISCOVERY_FINISHED) {
                                if (!bluetooth.isDiscovering) close()
                                return
                            }
                            @Suppress("DEPRECATION")
                            val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                            if (device.type == BluetoothDevice.DEVICE_TYPE_LE) return
                            val rssi = if (intent.hasExtra(BluetoothDevice.EXTRA_RSSI)) {
                                intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, 0).toInt()
                            } else null
                            found(device, rssi)
                        }
                    }
                    ContextCompat.registerReceiver(context, receiver, IntentFilter(BluetoothDevice.ACTION_FOUND).apply {
                        addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                    }, ContextCompat.RECEIVER_EXPORTED)
                    var ownsDiscovery = false
                    try {
                        if (!bluetooth.isDiscovering) {
                            if (!bluetooth.startDiscovery()) throw IOException("Classic discovery rejected")
                            ownsDiscovery = true
                        }
                        awaitClose { }
                    } finally {
                        context.unregisterReceiver(receiver)
                        if (ownsDiscovery) runCatching { bluetooth.cancelDiscovery() }
                    }
                }
            }.flowOn(ioDispatcher).buffer(Channel.CONFLATED).collect {
                val updates = synchronized(lock) { pending.values.toList().also { pending.clear() } }
                updates.forEach(onDevice)
            }
        }
    }

    companion object {
        const val MAX_DEVICES = 40
        fun requiredPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
}

/** The OEM scanner may retain this callback after stopScan(). */
private class DetachableBleScanCallback(
    @Volatile private var delegate: ScanCallback?
) : ScanCallback() {
    fun detach() { delegate = null }

    override fun onScanResult(callbackType: Int, result: ScanResult) {
        delegate?.onScanResult(callbackType, result)
    }

    override fun onBatchScanResults(results: MutableList<ScanResult>) {
        delegate?.onBatchScanResults(results)
    }

    override fun onScanFailed(errorCode: Int) {
        delegate?.onScanFailed(errorCode)
    }
}

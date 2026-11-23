package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkInfo
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.widget.ImageView
import android.widget.TextView
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeClassicConnectivityWifiTest {

    @Suppress("DEPRECATION")
    @Test
    fun connectedWifiWithUnknownSsidUsesRssiSignalInsteadOfNeutral() {
        val baseContext = RuntimeEnvironment.getApplication()
        val wifiInfo = mockk<WifiInfo> {
            every { networkId } returns 1
            every { ssid } returns WifiManager.UNKNOWN_SSID
            every { rssi } returns -60
        }
        val wifiManager = mockk<WifiManager> {
            every { isWifiEnabled } returns true
            every { connectionInfo } returns wifiInfo
        }
        val context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { getSystemService(Context.WIFI_SERVICE) } returns wifiManager
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        fun rowViews() = HomeClassicConnectivityController.RowViews(
            icon = ImageView(baseContext),
            title = TextView(baseContext),
            detail = TextView(baseContext)
        )
        try {
            val controller = HomeClassicConnectivityController(
                context = context,
                lifecycleScope = scope,
                bluetoothViews = rowViews(),
                wifiViews = rowViews(),
                gpsViews = rowViews()
            )
            val sampleMethod = HomeClassicConnectivityController::class.java
                .getDeclaredMethod("sampleWifiRow")
                .apply { isAccessible = true }

            val row = sampleMethod.invoke(controller) as ClassicConnectionRow
            assertEquals(ClassicConnectionRow("Wi-Fi", "Conectado | Buena", ClassicSignalLevel.GOOD), row)

            every { wifiInfo.rssi } returns -48
            assertEquals(
                ClassicConnectionRow("Wi-Fi", "Conectado | Excelente", ClassicSignalLevel.EXCELLENT),
                sampleMethod.invoke(controller)
            )

            every { wifiInfo.rssi } returns -78
            assertEquals(
                ClassicConnectionRow("Wi-Fi", "Conectado | Debil", ClassicSignalLevel.WEAK),
                sampleMethod.invoke(controller)
            )

            every { wifiInfo.rssi } returns -127
            assertEquals(
                ClassicConnectionRow("Wi-Fi", "Conectado | No disponible", ClassicSignalLevel.NONE),
                sampleMethod.invoke(controller)
            )
        } finally {
            scope.cancel()
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun connectedWifiWithRedactedNetworkIdAndUnknownSsidFallsBackToActiveNetworkInfo() {
        val baseContext = RuntimeEnvironment.getApplication()
        val wifiInfo = mockk<WifiInfo> {
            every { networkId } returns -1
            every { ssid } returns WifiManager.UNKNOWN_SSID
            every { rssi } returns -58
        }
        val wifiManager = mockk<WifiManager> {
            every { isWifiEnabled } returns true
            every { connectionInfo } returns wifiInfo
        }
        val activeNetwork = mockk<NetworkInfo> {
            every { isConnected } returns true
            every { type } returns ConnectivityManager.TYPE_WIFI
        }
        val connectivityManager = mockk<ConnectivityManager> {
            every { activeNetworkInfo } returns activeNetwork
        }
        val context = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { getSystemService(Context.WIFI_SERVICE) } returns wifiManager
            every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        fun rowViews() = HomeClassicConnectivityController.RowViews(
            icon = ImageView(baseContext),
            title = TextView(baseContext),
            detail = TextView(baseContext)
        )
        try {
            val controller = HomeClassicConnectivityController(
                context = context,
                lifecycleScope = scope,
                bluetoothViews = rowViews(),
                wifiViews = rowViews(),
                gpsViews = rowViews()
            )
            val sampleMethod = HomeClassicConnectivityController::class.java
                .getDeclaredMethod("sampleWifiRow")
                .apply { isAccessible = true }

            val row = sampleMethod.invoke(controller) as ClassicConnectionRow
            assertEquals(ClassicConnectionRow("Wi-Fi", "Conectado | Buena", ClassicSignalLevel.GOOD), row)

            every { connectivityManager.activeNetworkInfo } returns null
            assertEquals(
                ClassicConnectionRow("Wi-Fi", "Disponible", ClassicSignalLevel.NONE),
                sampleMethod.invoke(controller)
            )
        } finally {
            scope.cancel()
        }
    }
}

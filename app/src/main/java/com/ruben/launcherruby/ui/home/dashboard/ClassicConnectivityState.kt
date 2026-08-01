package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.location.GnssFixQuality

enum class ClassicSignalLevel { NONE, WEAK, GOOD, EXCELLENT }

data class ClassicConnectionRow(
    val title: String,
    val detail: String,
    val level: ClassicSignalLevel
)

data class ClassicConnectivityState(
    val bluetooth: ClassicConnectionRow,
    val wifi: ClassicConnectionRow,
    val gps: ClassicConnectionRow
) {
    companion object {
        fun wifiLevel(rssi: Int?): ClassicSignalLevel = when {
            rssi == null -> ClassicSignalLevel.NONE
            rssi >= -55 -> ClassicSignalLevel.EXCELLENT
            rssi >= -67 -> ClassicSignalLevel.GOOD
            else -> ClassicSignalLevel.WEAK
        }

        fun gpsLabel(quality: GnssFixQuality?, accuracyM: Float?): String = when (quality) {
            null, GnssFixQuality.SEARCHING -> "Sin fix"
            GnssFixQuality.WEAK -> "Debil"
            GnssFixQuality.LOCKED -> if (accuracyM != null && accuracyM <= 10f) "Excelente" else "Buena"
        }
    }
}

package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.ui.home.map.HomeGpsStatus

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
        fun gpsRow(status: HomeGpsStatus, signal: GnssSignalSnapshot, accuracyM: Float?): ClassicConnectionRow {
            if (status != HomeGpsStatus.FRESH) {
                val reason = when (status) {
                    HomeGpsStatus.DISABLED -> "Desactivado"
                    HomeGpsStatus.PERMISSION_REQUIRED -> "Sin permiso"
                    HomeGpsStatus.PROVIDERS_DISABLED -> "Ubicación apagada"
                    HomeGpsStatus.UNAVAILABLE -> "Sin servicio"
                    else -> "Sin fix"
                }
                return ClassicConnectionRow("GPS", reason, ClassicSignalLevel.NONE)
            }
            val accuracy = accuracyM?.takeIf { it.isFinite() && it >= 0f }
            val level = when (signal.quality) {
                null, GnssFixQuality.SEARCHING -> ClassicSignalLevel.NONE
                GnssFixQuality.WEAK -> ClassicSignalLevel.WEAK
                GnssFixQuality.LOCKED -> if (accuracy != null && accuracy <= 10f) ClassicSignalLevel.EXCELLENT else ClassicSignalLevel.GOOD
            }
            val detail = buildList {
                add(when (level) {
                    ClassicSignalLevel.EXCELLENT -> "Excelente"
                    ClassicSignalLevel.GOOD -> "Buena"
                    ClassicSignalLevel.WEAK -> "Debil"
                    ClassicSignalLevel.NONE -> "Sin fix"
                })
                if (level != ClassicSignalLevel.NONE) {
                    if (signal.satellitesUsedInFix > 0) add("${signal.satellitesUsedInFix} sat")
                    if (accuracy != null) add("${accuracy.toInt()} m")
                }
            }.joinToString(" | ")
            return ClassicConnectionRow("GPS", detail, level)
        }

        fun wifiLevel(rssi: Int?): ClassicSignalLevel = when {
            rssi == null -> ClassicSignalLevel.NONE
            rssi >= -55 -> ClassicSignalLevel.EXCELLENT
            rssi >= -67 -> ClassicSignalLevel.GOOD
            else -> ClassicSignalLevel.WEAK
        }

    }
}

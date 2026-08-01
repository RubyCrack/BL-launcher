package com.ruben.launcherruby.features.maps.location

data class GnssSignalSnapshot(
    val quality: GnssFixQuality? = null,
    val satellitesUsedInFix: Int = 0,
    val maxCn0DbHz: Float = 0f
)

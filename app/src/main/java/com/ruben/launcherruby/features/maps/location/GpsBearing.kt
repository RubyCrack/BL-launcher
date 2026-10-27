package com.ruben.launcherruby.features.maps.location

import android.location.Location

internal fun Location.movingGpsBearing(): Float? = bearing.takeIf {
    hasBearing() && it.isFinite() && hasSpeed() && speed.isFinite() && speed > 0.5f
}

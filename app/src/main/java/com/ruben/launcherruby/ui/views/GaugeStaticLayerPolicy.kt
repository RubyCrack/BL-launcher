package com.ruben.launcherruby.ui.views

/** Avoids allocating gauge bitmap caches before telemetry defines their labels and ranges. */
internal object GaugeStaticLayerPolicy {
    fun shouldBuild(configured: Boolean, hasSize: Boolean): Boolean = configured && hasSize
}

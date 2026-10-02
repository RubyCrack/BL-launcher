package com.ruben.launcherruby.core.thermal

/** Last completed watchdog check, separate from render state to avoid new Flow emissions. */
internal object ThermalWatchdogDiagnostics {
    data class Reading(val temperatureC: Int?, val sensor: String?, val checkedAtMs: Long)
    @Volatile var latest: Reading? = null
}

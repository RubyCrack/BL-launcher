package com.ruben.launcherruby.core.thermal

import java.util.concurrent.atomic.AtomicReference

/** Last completed watchdog check, separate from render state to avoid new Flow emissions. */
internal object ThermalWatchdogDiagnostics {
    data class Reading(val temperatureC: Int?, val sensor: String?, val checkedAtMs: Long)

    private val ref = AtomicReference<Reading?>(null)

    var latest: Reading?
        get() = ref.get()
        set(value) {
            ref.set(value)
        }

    fun current(): Reading? = ref.get()

    fun record(temperatureC: Int?, sensor: String?, checkedAtMs: Long) {
        ref.set(Reading(temperatureC, sensor, checkedAtMs))
    }

    fun clear() {
        ref.set(null)
    }
}

package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig

/** OEM decoded units are known for this profile; physical accuracy remains unvalidated. */
internal object ExperimentalConsumptionPolicy {
    const val LITERS_PER_100_KM = "L/100km"
    const val UNKNOWN_UNIT = "unknown"

    fun unitFor(config: JancarCanBoxConfig): String = if (
        config.brand.equals("Citroen", ignoreCase = true) &&
        config.model.equals("C4L", ignoreCase = true) &&
        config.year.filter(Char::isDigit) == "20102012" &&
        config.canbox.equals("Raise", ignoreCase = true) &&
        config.protocol == "睿志诚_标致雪铁龙车系_串口通信协议_拆V2.08.016.pdf"
    ) LITERS_PER_100_KM else UNKNOWN_UNIT

    fun confirmed(value: Float, sampledAtMs: Long, nowMs: Long): Float? = value.takeIf {
        it.isFinite() && it >= 0f && sampledAtMs in 1..nowMs && nowMs - sampledAtMs <= 5_000L
    }

    fun direct(decodedFuel: Float, unit: String, deliveredAtMs: Long, nowMs: Long): Float? =
        if (unit == LITERS_PER_100_KM && decodedFuel <= 6553.4f)
            confirmed(decodedFuel, deliveredAtMs, nowMs) else null
}

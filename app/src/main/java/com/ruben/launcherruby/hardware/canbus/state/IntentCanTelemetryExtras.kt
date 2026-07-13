package com.ruben.launcherruby.hardware.canbus.state

import android.content.Intent

internal class IntentCanTelemetryExtras(private val intent: Intent) : CanTelemetryExtras {
    override fun contains(key: String): Boolean = intent.hasExtra(key)

    @Suppress("DEPRECATION")
    override fun value(key: String): Any? = runCatching { intent.extras?.get(key) }.getOrNull()
}

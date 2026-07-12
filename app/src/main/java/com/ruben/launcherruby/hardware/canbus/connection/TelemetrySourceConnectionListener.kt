package com.ruben.launcherruby.hardware.canbus.connection

import android.content.Intent
import com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient

internal interface TelemetrySourceConnectionListener {
    fun onCarIntent(intent: Intent)
    fun onTorqueIntent(intent: Intent)
    fun onNativeCanState(state: JancarCanBusClient.NativeCanState)
    fun onCarServiceState(state: JancarCarServiceClient.CarServiceState)
    fun onWatchdogTick(nowMs: Long)
}

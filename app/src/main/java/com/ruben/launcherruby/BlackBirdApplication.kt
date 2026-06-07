package com.ruben.launcherruby

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.app.Application
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.hardware.canbus.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.JancarCanBusClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.core.common.OfflineCrashReporter

class BlackBirdApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        OfflineCrashReporter.install(this)
        AppRegistryManager.prewarm(this)
        JancarCanBusClient.start(this)
        JancarCarServiceClient.start(this)
        JancarMcuEventMonitor.start(this)
    }
}

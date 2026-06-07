package com.ruben.launcherruby

import android.app.Application
import com.ruben.launcherruby.utils.AppRegistryManager
import com.ruben.launcherruby.utils.JancarCarServiceClient
import com.ruben.launcherruby.utils.JancarCanBusClient
import com.ruben.launcherruby.utils.OfflineCrashReporter

class BlackBirdApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        OfflineCrashReporter.install(this)
        AppRegistryManager.prewarm(this)
        JancarCanBusClient.start(this)
        JancarCarServiceClient.start(this)
    }
}

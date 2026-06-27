package com.ruben.launcherruby

import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.hardware.canbus.CanBusDiagnosticLogger
import android.app.Application
import android.content.Context
import com.ruben.launcherruby.hardware.apps.AppRegistryManager
import com.ruben.launcherruby.hardware.canbus.JancarCarServiceClient
import com.ruben.launcherruby.hardware.canbus.JancarCanBusClient
import com.ruben.launcherruby.hardware.canbus.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.canbus.JancarRadioClient
import com.ruben.launcherruby.hardware.canbus.JancarBluetoothClient
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.core.common.OfflineCrashReporter
import com.ruben.launcherruby.core.common.MainThreadWatchdog

class BlackBirdApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        OfflineCrashReporter.install(this)
        // Captura congelados del Main Thread (ANR) que el crash reporter no ve por no ser excepciones.
        MainThreadWatchdog.install(this)
        AppRegistryManager.prewarm(this)
        JancarCanBusClient.start(this)
        JancarCarServiceClient.start(this)
        JancarMediaSourceClient.start(this)
        JancarRadioClient.start(this)
        JancarBluetoothClient.start(this)
        JancarMcuEventMonitor.start(this)

        val prefs = getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        if (prefs.getBoolean(Prefs.Key.AUTO_START_CAN_LOG, Prefs.Default.AUTO_START_CAN_LOG)) {
            com.ruben.launcherruby.hardware.canbus.CanBusDiagnosticLogger.startSession(this, silent = true)
            // Retrasar el Toast 5 segundos para asegurar que el WindowManager de la radio ha cargado y no crashee
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                com.ruben.launcherruby.core.common.AlertUtils.show(this, "Registro CAN Auto-Iniciado")
            }, 5000)
        }
    }
}

package com.ruben.launcherruby.core.updater

import android.content.Context
import android.util.Log
import com.ruben.launcherruby.core.prefs.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One opportunity per Application process, after Home's first frame. */
internal class OtaStartupUpdates(private val scope: CoroutineScope) {
    private var attempted = false

    fun start(context: Context) {
        if (attempted) return
        attempted = true
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(Prefs.Key.OTA_PREPARE_ON_START, Prefs.Default.OTA_PREPARE_ON_START) ||
            OtaUpdater.state.value.phase != OtaState.Phase.IDLE) return
        val channel = OtaChannel.fromStored(prefs.getString(Prefs.Key.OTA_CHANNEL, Prefs.Default.OTA_CHANNEL))
        if (!OtaUpdater.selectChannel(channel)) return
        scope.launch {
            try {
                val result = OtaUpdater.check(app, channel) ?: return@launch
                if (!prefs.getBoolean(Prefs.Key.OTA_PREPARE_ON_START, false) || OtaUpdater.channel != channel ||
                    OtaChannel.fromStored(prefs.getString(Prefs.Key.OTA_CHANNEL, Prefs.Default.OTA_CHANNEL)) != channel ||
                    OtaUpdater.state.value !== result) return@launch
                when (result.phase) {
                    OtaState.Phase.AVAILABLE -> {
                        OtaUpdateNotifications.showStatus(app, result)
                        OtaUpdater.startDownload(app)
                        if (OtaUpdater.state.value.phase == OtaState.Phase.ERROR) {
                            OtaUpdateNotifications.showStatus(app, OtaUpdater.state.value)
                        }
                    }
                    OtaState.Phase.READY -> OtaUpdateNotifications.showStatus(app, result)
                    else -> Unit
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                Log.w("OtaStartup", "No se pudo preparar la actualización al iniciar", failure)
            }
        }
    }
}

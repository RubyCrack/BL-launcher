package com.ruben.launcherruby.core.updater

import android.content.Context
import android.util.Log
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.utils.JancarMcuEventMonitor
import com.ruben.launcherruby.utils.McuState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** One opportunity per Application process, after Home's first frame. */
internal class OtaStartupUpdates(
    private val scope: CoroutineScope,
    private val powerState: StateFlow<McuState> = JancarMcuEventMonitor.state
) {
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
            val powerAtStart = powerState.value
            if (!powerAtStart.powerAwake) return@launch
            try {
                val result = OtaUpdater.check(app, channel) ?: return@launch
                if (result.phase == OtaState.Phase.IDLE) {
                    OtaUpdater.restoreVerifiedApk(app)
                    return@launch
                }
                fun isCurrent(snapshot: OtaState) = OtaUpdater.state.value === snapshot && OtaUpdater.channel == channel &&
                    prefs.getBoolean(Prefs.Key.OTA_PREPARE_ON_START, false) &&
                    OtaChannel.fromStored(prefs.getString(Prefs.Key.OTA_CHANNEL, Prefs.Default.OTA_CHANNEL)) == channel
                fun showStatus(snapshot: OtaState) {
                    OtaUpdateNotifications.showStatus(app, snapshot) { isCurrent(snapshot) }
                }
                if (!isCurrent(result)) return@launch
                when (result.phase) {
                    OtaState.Phase.AVAILABLE -> {
                        showStatus(result)
                        OtaUpdater.startDownload(app) {
                            val power = powerState.value
                            isCurrent(result) && power.powerAwake && power.powerRevision == powerAtStart.powerRevision
                        }
                        val afterStart = OtaUpdater.state.value
                        if (afterStart.phase == OtaState.Phase.ERROR) showStatus(afterStart)
                    }
                    OtaState.Phase.READY -> showStatus(result)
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

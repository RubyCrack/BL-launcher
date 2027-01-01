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
        val powerAtStart = powerState.value
        if (!powerAtStart.powerAwake) return
        if (!OtaUpdater.selectChannel(channel)) return
        scope.launch {
            fun samePowerCycle(): Boolean {
                val power = powerState.value
                return power.powerAwake && power.powerRevision == powerAtStart.powerRevision
            }
            fun stillEnabled() = OtaUpdater.channel == channel &&
                prefs.getBoolean(Prefs.Key.OTA_PREPARE_ON_START, Prefs.Default.OTA_PREPARE_ON_START) &&
                OtaChannel.fromStored(prefs.getString(Prefs.Key.OTA_CHANNEL, Prefs.Default.OTA_CHANNEL)) == channel
            if (!samePowerCycle() || !stillEnabled()) return@launch
            try {
                val result = OtaUpdater.check(app, channel) ?: return@launch
                if (result.phase == OtaState.Phase.IDLE) {
                    OtaUpdater.restoreVerifiedApk(app)
                    return@launch
                }
                fun isCurrent(snapshot: OtaState) = OtaUpdater.state.value === snapshot && stillEnabled()
                fun showStatus(snapshot: OtaState) {
                    OtaUpdateNotifications.showStatus(app, snapshot) { isCurrent(snapshot) }
                }
                if (!isCurrent(result)) return@launch
                when (result.phase) {
                    OtaState.Phase.AVAILABLE -> {
                        showStatus(result)
                        OtaUpdater.startDownload(app) { isCurrent(result) && samePowerCycle() }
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

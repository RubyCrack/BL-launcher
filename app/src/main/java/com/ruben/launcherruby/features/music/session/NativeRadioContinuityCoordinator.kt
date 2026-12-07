package com.ruben.launcherruby.features.music.session

import android.os.SystemClock
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import com.ruben.launcherruby.utils.JancarMcuEventMonitor

internal object NativeRadioContinuityProcess {
    private const val WINDOW_MS = 12L * 60L * 60L * 1_000L
    private val gate = NativeRadioContinuityGate(WINDOW_MS)
    private var powerRevision = JancarMcuEventMonitor.state.value.powerRevision

    private fun powerAllowsRecovery(): Boolean {
        val power = JancarMcuEventMonitor.state.value
        if (!power.powerAwake || power.powerRevision != powerRevision) gate.clear()
        powerRevision = power.powerRevision
        return power.powerAwake
    }

    @Synchronized
    fun clear() = gate.clear()

    @Synchronized
    fun recordLaunch(
        packageName: String,
        launched: Boolean,
        route: String,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        if (!powerAllowsRecovery() || !launched) return false
        if (!JancarAppCatalog.isNativeRadioPackage(packageName)) {
            gate.clear()
            return false
        }
        val armed = gate.arm(packageName, isNativeRadio = true, nowMs = nowMs)
        if (armed) {
            CanBusDiagnosticLogger.log(
                "IRADIO_CONTINUITY_ARMED package=$packageName route=$route elapsedMs=$nowMs"
            )
        }
        return armed
    }

    @Synchronized
    fun recheckDelayMs(nowMs: Long): Long? =
        if (powerAllowsRecovery()) gate.recheckDelayMs(nowMs) else null

    @Synchronized
    fun isCurrent(recovery: NativeRadioContinuityGate.Recovery): Boolean =
        powerAllowsRecovery() && gate.isCurrent(recovery)

    @Synchronized
    fun abandon(recovery: NativeRadioContinuityGate.Recovery) = gate.abandon(recovery)

    @Synchronized
    fun completed(recovery: NativeRadioContinuityGate.Recovery, reopened: Boolean, nowMs: Long): Long? =
        if (powerAllowsRecovery()) gate.completed(recovery, reopened, nowMs) else null

    @Synchronized
    fun evaluate(
        homeForeground: Boolean,
        radioActive: Boolean,
        noMediaActive: Boolean,
        nowMs: Long
    ): NativeRadioContinuityGate.Recovery? = if (!powerAllowsRecovery()) {
        null
    } else {
        gate.evaluate(
            homeForeground = homeForeground,
            radioActive = radioActive,
            noMediaActive = noMediaActive,
            nowMs = nowMs
        )
    }
}

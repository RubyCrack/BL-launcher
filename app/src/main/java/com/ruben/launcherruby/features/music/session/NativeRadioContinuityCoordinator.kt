package com.ruben.launcherruby.features.music.session

import android.os.SystemClock
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger

internal class NativeRadioContinuityCoordinator(windowMs: Long) {
    private val gate = NativeRadioContinuityGate(windowMs)

    @Synchronized
    fun recordLaunch(
        packageName: String,
        isNativeRadio: Boolean,
        launched: Boolean,
        nowMs: Long
    ): Boolean {
        if (!launched) return false
        if (!isNativeRadio) {
            gate.clear()
            return false
        }
        return gate.arm(packageName, true, nowMs)
    }

    @Synchronized
    fun recheckDelayMs(nowMs: Long): Long? = gate.recheckDelayMs(nowMs)

    @Synchronized
    fun isCurrent(recovery: NativeRadioContinuityGate.Recovery): Boolean = gate.isCurrent(recovery)

    @Synchronized
    fun completed(recovery: NativeRadioContinuityGate.Recovery, reopened: Boolean, nowMs: Long): Long? =
        gate.completed(recovery, reopened, nowMs)

    @Synchronized
    fun evaluate(
        homeForeground: Boolean,
        radioActive: Boolean,
        noMediaActive: Boolean,
        nowMs: Long
    ): NativeRadioContinuityGate.Recovery? = gate.evaluate(
        homeForeground = homeForeground,
        radioActive = radioActive,
        noMediaActive = noMediaActive,
        nowMs = nowMs
    )
}

internal object NativeRadioContinuityProcess {
    private const val WINDOW_MS = 12L * 60L * 60L * 1_000L
    private val coordinator = NativeRadioContinuityCoordinator(WINDOW_MS)

    fun recordLaunch(
        packageName: String,
        launched: Boolean,
        route: String,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        val armed = coordinator.recordLaunch(
            packageName = packageName,
            isNativeRadio = JancarAppCatalog.isNativeRadioPackage(packageName),
            launched = launched,
            nowMs = nowMs
        )
        if (armed) {
            CanBusDiagnosticLogger.log(
                "IRADIO_CONTINUITY_ARMED package=$packageName route=$route elapsedMs=$nowMs"
            )
        }
        return armed
    }

    fun recheckDelayMs(nowMs: Long): Long? = coordinator.recheckDelayMs(nowMs)

    fun isCurrent(recovery: NativeRadioContinuityGate.Recovery): Boolean = coordinator.isCurrent(recovery)

    fun completed(recovery: NativeRadioContinuityGate.Recovery, reopened: Boolean, nowMs: Long): Long? =
        coordinator.completed(recovery, reopened, nowMs)

    fun evaluate(
        homeForeground: Boolean,
        radioActive: Boolean,
        noMediaActive: Boolean,
        nowMs: Long
    ): NativeRadioContinuityGate.Recovery? = coordinator.evaluate(
        homeForeground = homeForeground,
        radioActive = radioActive,
        noMediaActive = noMediaActive,
        nowMs = nowMs
    )
}

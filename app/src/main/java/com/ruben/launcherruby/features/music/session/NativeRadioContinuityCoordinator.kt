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
    ): Boolean = launched && gate.arm(packageName, isNativeRadio, nowMs)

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

package com.ruben.launcherruby.features.maps

import com.ruben.launcherruby.core.diagnostics.performance.StartupMapPhase
import java.util.EnumSet

internal object MapStartupUiPolicy {
    fun shouldRefreshFallback(phase: StartupMapPhase): Boolean = phase == StartupMapPhase.FAILED
}

internal class MapStartupPhaseEmitter(
    private val callback: (StartupMapPhase, String?) -> Unit = { _, _ -> }
) {
    private val emitted = EnumSet.noneOf(StartupMapPhase::class.java)
    private var released = false

    @Synchronized
    fun emit(phase: StartupMapPhase) {
        if (!released && emitted.add(phase)) callback(phase, null)
    }

    @Synchronized
    fun fail(error: Throwable) {
        if (!released && emitted.add(StartupMapPhase.FAILED)) {
            callback(StartupMapPhase.FAILED, error.javaClass.simpleName)
        }
    }

    @Synchronized
    fun release() {
        released = true
    }
}

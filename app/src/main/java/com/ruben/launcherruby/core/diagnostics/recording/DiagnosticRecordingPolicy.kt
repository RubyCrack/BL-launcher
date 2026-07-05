package com.ruben.launcherruby.core.diagnostics.recording

internal object DiagnosticRecordingPolicy {
    enum class Action { START_CAN, STOP_CAN_THEN_START_PERF, STOP_PERF, IGNORE }

    fun next(canActive: Boolean, perfActive: Boolean, handoffInProgress: Boolean): Action = when {
        handoffInProgress -> Action.IGNORE
        perfActive -> Action.STOP_PERF
        canActive -> Action.STOP_CAN_THEN_START_PERF
        else -> Action.START_CAN
    }
}

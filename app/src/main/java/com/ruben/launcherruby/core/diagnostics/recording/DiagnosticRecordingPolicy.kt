package com.ruben.launcherruby.core.diagnostics.recording

internal object DiagnosticRecordingPolicy {
    enum class Action { START_CAN, STOP_CAN_THEN_START_PERF, STOP_PERF, STOP_COMBINED, IGNORE }

    fun next(canActive: Boolean, perfActive: Boolean, handoffInProgress: Boolean, combinedOwned: Boolean = false): Action = when {
        handoffInProgress -> Action.IGNORE
        combinedOwned -> Action.STOP_COMBINED
        perfActive -> Action.STOP_PERF
        canActive -> Action.STOP_CAN_THEN_START_PERF
        else -> Action.START_CAN
    }
}

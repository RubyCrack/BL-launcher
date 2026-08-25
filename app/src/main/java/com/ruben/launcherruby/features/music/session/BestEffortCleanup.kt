package com.ruben.launcherruby.features.music.session

/** Runs every cleanup action so one failing Binder call cannot abort the remaining teardown. */
internal object BestEffortCleanup {
    fun runAll(vararg actions: () -> Unit): RuntimeException? {
        var firstFailure: RuntimeException? = null
        actions.forEach { action ->
            try {
                action()
            } catch (failure: RuntimeException) {
                if (firstFailure == null) firstFailure = failure
            }
        }
        return firstFailure
    }
}

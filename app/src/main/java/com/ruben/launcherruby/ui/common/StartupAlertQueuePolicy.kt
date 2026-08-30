package com.ruben.launcherruby.ui.common

/** Keeps a queued startup warning from being displaced by weaker feedback. */
internal object StartupAlertQueuePolicy {
    fun shouldReplace(
        pending: InAppAlertPriority?,
        incoming: InAppAlertPriority
    ): Boolean = pending == null || incoming.ordinal >= pending.ordinal
}

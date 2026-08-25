package com.ruben.launcherruby.ui.common

/** Keeps transient driving feedback useful without allowing weaker messages to hide warnings. */
enum class InAppAlertPriority {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

object InAppAlertPolicy {
    fun shouldReplace(
        activePriority: InAppAlertPriority?,
        incomingPriority: InAppAlertPriority
    ): Boolean = activePriority == null || incomingPriority.ordinal >= activePriority.ordinal
}

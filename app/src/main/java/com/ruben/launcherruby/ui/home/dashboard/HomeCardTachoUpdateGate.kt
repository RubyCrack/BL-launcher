package com.ruben.launcherruby.ui.home.dashboard

internal object HomeCardTachoUpdateGate {
    fun shouldUpdate(nowMs: Long, lastUpdateMs: Long, intervalMs: Long): Boolean =
        nowMs - lastUpdateMs >= intervalMs
}

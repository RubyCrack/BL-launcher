package com.ruben.launcherruby.ui.home.dashboard

internal object HomeCardMapInflationGate {
    fun shouldInflate(alreadyInflated: Boolean): Boolean = !alreadyInflated
}

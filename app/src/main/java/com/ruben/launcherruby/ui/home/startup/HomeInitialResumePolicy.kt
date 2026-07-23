package com.ruben.launcherruby.ui.home.startup

internal object HomeInitialResumePolicy {
    fun shouldApplyImmediately(startupSettled: Boolean): Boolean = startupSettled
}

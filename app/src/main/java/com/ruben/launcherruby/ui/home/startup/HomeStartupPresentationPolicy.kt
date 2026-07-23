package com.ruben.launcherruby.ui.home.startup

internal enum class HomeStartupPresentationOwner {
    SHELL,
    ESSENTIALS,
    DECORATIVE
}

internal object HomeStartupPresentationPolicy {
    fun allowsMotion(owner: HomeStartupPresentationOwner): Boolean =
        owner == HomeStartupPresentationOwner.DECORATIVE
}

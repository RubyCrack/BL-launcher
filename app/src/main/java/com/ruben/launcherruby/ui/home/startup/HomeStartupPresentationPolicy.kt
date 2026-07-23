package com.ruben.launcherruby.ui.home.startup

internal enum class HomeStartupPresentationOwner {
    SHELL,
    ESSENTIALS,
    DECORATIVE
}

internal enum class HomeThemeApplyReason {
    COLD_SHELL,
    COLD_DECORATIVE,
    REGULAR
}

internal object HomeStartupPresentationPolicy {
    fun allowsMotion(owner: HomeStartupPresentationOwner): Boolean =
        owner == HomeStartupPresentationOwner.DECORATIVE

    fun shouldRenderWallpaper(reason: HomeThemeApplyReason): Boolean =
        reason != HomeThemeApplyReason.COLD_DECORATIVE
}

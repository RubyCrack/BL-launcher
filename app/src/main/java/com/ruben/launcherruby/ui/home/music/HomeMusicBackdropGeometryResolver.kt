package com.ruben.launcherruby.ui.home.music

import android.view.ViewGroup

internal object HomeMusicBackdropGeometryResolver {
    fun resolve(
        parent: ViewGroup,
        profile: HomeMusicBackdropProfile
    ): HomeMusicBackdropGeometry? {
        val width = parent.width - parent.paddingLeft - parent.paddingRight
        val height = parent.height - parent.paddingTop - parent.paddingBottom
        if (width <= 0 || height <= 0) return null
        return HomeMusicBackdropGeometry(profile, width, height)
    }
}

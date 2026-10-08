package com.ruben.launcherruby.ui.home.music

import android.view.View
import android.view.ViewGroup

/** Dashboard-owned foreground views used to keep the actual current glyph/control bounds dark. */
internal data class HomeMusicBackdropForegroundAnchors(
    val horizontalContent: List<View> = emptyList(),
    val headerContent: List<View> = emptyList(),
    val lowerContent: List<View> = emptyList(),
    val bottomControls: List<View> = emptyList()
)

internal object HomeMusicBackdropGeometryResolver {
    @Suppress("UNUSED_PARAMETER")
    fun resolve(
        parent: ViewGroup,
        profile: HomeMusicBackdropProfile,
        anchors: HomeMusicBackdropForegroundAnchors,
        density: Float
    ): HomeMusicBackdropGeometry? {
        val width = parent.width - parent.paddingLeft - parent.paddingRight
        val height = parent.height - parent.paddingTop - parent.paddingBottom
        if (width <= 0 || height <= 0 || density <= 0f) return null
        return HomeMusicBackdropGeometry(profile, width, height, (8f * density + .5f).toInt().coerceAtLeast(1))
    }
}
